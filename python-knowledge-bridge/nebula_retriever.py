from __future__ import annotations

import ctypes
import logging
import queue
import socket
import sys
import threading
from typing import Any, Callable, Dict, List, Sequence, Tuple, TypeVar

from config import Settings

logger = logging.getLogger("uvicorn.error")
T = TypeVar("T")


class NebulaRetriever:
    """Lazy adapter around the original project's NebulaDatabase implementation."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self._database = None
        self._parse_result = None
        self._space_dict: Dict[int, str] | None = None
        self._lock = threading.RLock()
        self._write_lock = threading.Lock()
        self._pool_size = max(1, min(8, int(getattr(settings, "nebula_session_pool_size", 4) or 4)))
        self._pool_sem = threading.BoundedSemaphore(self._pool_size)
        self._session_pool: queue.Queue[Any] = queue.Queue(maxsize=self._pool_size)
        self._pooled_mode = False
        self._pool_epoch = 0

    def _load_nebula_module(self):
        project_root = str(self.settings.project_root)
        if project_root not in sys.path:
            sys.path.insert(0, project_root)

        from nebula.NebulaDatabase import nebula_database, parse_Res, space_dict

        if self._parse_result is None:
            self._parse_result = parse_Res
        if self._space_dict is None:
            self._space_dict = dict(space_dict)
        return nebula_database

    def _ensure_database(self):
        if self._database is not None:
            return self._database

        # The original helper retries without reducing its retry counter when
        # ConnectionPool.init returns False. Fail fast before constructing it so
        # an unavailable graph does not leave an API worker spinning forever.
        try:
            with socket.create_connection(
                (self.settings.nebula_host, self.settings.nebula_port), timeout=2
            ):
                pass
        except OSError as exception:
            raise RuntimeError(
                f"NebulaGraph 未连接：{self.settings.nebula_host}:{self.settings.nebula_port}"
            ) from exception

        nebula_database = self._load_nebula_module()
        try:
            self._database = nebula_database(
                account=self.settings.nebula_account,
                password=self.settings.nebula_password,
                ip=self.settings.nebula_host,
                port=self.settings.nebula_port,
                max_try=3,
            )
        except SystemExit as exception:
            self._database = None
            raise RuntimeError("NebulaGraph 连接池初始化或 Session 登录失败") from exception
        return self._database

    @staticmethod
    def _is_connection_error(exc: BaseException) -> bool:
        msg = str(exc or "").lower()
        return any(
            token in msg
            for token in (
                "connection",
                "broken pipe",
                "eof",
                "socket",
                "session",
                "timeout",
                "timed out",
                "reset by peer",
                "closed",
                "transport",
                "network",
            )
        )

    def _reset_database(self, expected_epoch: int | None = None) -> None:
        with self._lock:
            if expected_epoch is not None and expected_epoch != self._pool_epoch:
                return
            self._drain_session_pool_locked()
            self._pooled_mode = False
            self._pool_epoch += 1
            if self._database is not None:
                try:
                    self._database.close()
                except Exception:
                    pass
                finally:
                    self._database = None

    def _drain_session_pool_locked(self) -> None:
        while True:
            try:
                sess = self._session_pool.get_nowait()
            except queue.Empty:
                break
            try:
                if hasattr(sess, "release"):
                    sess.release()
            except Exception:
                pass

    def _supports_session_pool(self, database: Any) -> bool:
        pool = getattr(database, "connection_pool", None)
        return pool is not None and callable(getattr(pool, "get_session", None))

    def _acquire_pooled_handle(self, database: Any) -> Tuple[Any, int, bool]:
        """受 BoundedSemaphore 限流获取池化 Session，并在锁内原子绑定 epoch 防 TOCTOU。"""
        self._pool_sem.acquire()
        sess = None
        try:
            with self._lock:
                epoch = self._pool_epoch
                try:
                    sess = self._session_pool.get_nowait()
                    return sess, epoch, True
                except queue.Empty:
                    pass
            account = getattr(database, "account", self.settings.nebula_account)
            password = getattr(database, "password", self.settings.nebula_password)
            sess = database.connection_pool.get_session(account, password)
            return sess, epoch, True
        except BaseException:
            if sess is not None:
                try:
                    if hasattr(sess, "release"):
                        sess.release()
                except Exception:
                    pass
            self._pool_sem.release()
            raise

    def _release_pooled_session(self, sess: Any, epoch: int, healthy: bool) -> None:
        try:
            if not healthy:
                try:
                    if hasattr(sess, "release"):
                        sess.release()
                except Exception:
                    pass
                return
            with self._lock:
                if epoch != self._pool_epoch:
                    try:
                        if hasattr(sess, "release"):
                            sess.release()
                    except Exception:
                        pass
                    return
                try:
                    self._session_pool.put_nowait(sess)
                    return
                except queue.Full:
                    pass
            try:
                if hasattr(sess, "release"):
                    sess.release()
            except Exception:
                pass
        finally:
            self._pool_sem.release()

    def _resolve_space_name(self, space_id: int) -> str:
        if self._space_dict is None:
            self._load_nebula_module()
        space_map = self._space_dict or {}
        if space_id not in space_map:
            raise ValueError(f"未知的 NebulaGraph 图空间 ID: {space_id}")
        return space_map[space_id]

    def _run_with_reconnect(self, operation: Callable[[Any], T]) -> T:
        for attempt in range(2):
            with self._lock:
                database = self._ensure_database()
                use_pool = self._supports_session_pool(database)
                if use_pool:
                    self._pooled_mode = True
            if use_pool:
                sess = None
                epoch = -1
                healthy = False
                try:
                    sess, epoch, _ = self._acquire_pooled_handle(database)
                    handle = type("_SessionHandle", (), {"session": sess})()
                    result = operation(handle)
                    healthy = True
                    return result
                except ValueError:
                    healthy = True
                    raise
                except Exception as exc:
                    healthy = False
                    conn_err = self._is_connection_error(exc)
                    if attempt == 0:
                        logger.warning("NebulaGraph 池化会话查询失败，正在回收并重试一次: %s", exc)
                        if conn_err:
                            self._reset_database(expected_epoch=epoch if epoch >= 0 else None)
                        continue
                    # 非连接级异常绝不连坐关闭全局 ConnectionPool，避免打崩在飞并发查询
                    if conn_err:
                        self._reset_database(expected_epoch=epoch if epoch >= 0 else None)
                    raise
                finally:
                    if sess is not None:
                        self._release_pooled_session(sess, epoch, healthy)
            else:
                with self._lock:
                    database = self._ensure_database()
                    try:
                        return operation(database)
                    except ValueError:
                        raise
                    except Exception as exc:
                        self._reset_database()
                        if attempt == 0:
                            logger.warning("NebulaGraph 查询失败，正在重置连接并重试一次: %s", exc)
                            continue
                        raise

    @staticmethod
    def _use_space_checked(database: Any, space_id: int, space_name: str) -> None:
        use_res = database.session.execute(f"USE {space_name}")
        if not use_res.is_succeeded():
            raise RuntimeError(
                f"NebulaGraph 切换图空间({space_name}, space_id={space_id})失败: {use_res.error_msg()}"
            )

    @staticmethod
    def _escape_nql_literal(value: str) -> str:
        return str(value).replace("\\", "\\\\").replace("'", "\\'")

    @staticmethod
    def _murmur64_fallback(data: bytes, seed: int = 0xC70F6907) -> int:
        m = ctypes.c_uint64(0xC6A4A7935BD1E995).value
        r = 47
        mask = 0xFFFFFFFFFFFFFFFF
        h = (seed & mask) ^ ((m * len(data)) & mask)
        off = (len(data) // 8) * 8
        for idx in range(0, off, 8):
            k = int.from_bytes(data[idx : idx + 8], "little")
            k = (k * m) & mask
            k = k ^ ((k >> r) & mask)
            k = (k * m) & mask
            h = h ^ k
            h = (h * m) & mask
        tail = len(data) & 7
        if tail >= 7:
            h ^= data[off + 6] << 48
        if tail >= 6:
            h ^= data[off + 5] << 40
        if tail >= 5:
            h ^= data[off + 4] << 32
        if tail >= 4:
            h ^= data[off + 3] << 24
        if tail >= 3:
            h ^= data[off + 2] << 16
        if tail >= 2:
            h ^= data[off + 1] << 8
        if tail >= 1:
            h ^= data[off]
            h = (h * m) & mask
        h = h ^ ((h >> r) & mask)
        h = (h * m) & mask
        h = h ^ ((h >> r) & mask)
        return ctypes.c_long(h).value

    def entity_vid(self, name: str) -> str:
        encoded = str(name).encode("utf-8")
        try:
            project_root = str(self.settings.project_root)
            if project_root not in sys.path:
                sys.path.insert(0, project_root)
            from nebula.NebulaDatabase import murmur64

            return str(murmur64(encoded))
        except Exception:
            return str(self._murmur64_fallback(encoded))

    _ENTITY_RANGE_BOUNDS: Tuple[str | None, ...] = (
        "", "A", "a", "一", "中", "分", "在", "数", "测", "系", "软", None
    )

    @staticmethod
    def _is_storage_memory_error(message: str | None) -> bool:
        text = str(message or "").lower()
        return "storagememoryexceeded" in text or "-3600" in text

    def _search_via_go(
        self, database: Any, entity_name: str, relation: str | None
    ) -> List[List[str]]:
        vid = self._escape_nql_literal(self.entity_vid(entity_name))
        where_clause = ""
        if relation is not None:
            escaped_rel = self._escape_nql_literal(relation)
            where_clause = f" WHERE properties(edge).name == '{escaped_rel}'"
        queries = [
            (
                f"GO FROM '{vid}' OVER relation{where_clause} "
                f"YIELD $^.entity.name AS head, properties(edge).name AS rel, $$.entity.name AS tail;"
            ),
            (
                f"GO FROM '{vid}' OVER relation REVERSELY{where_clause} "
                f"YIELD $$.entity.name AS head, properties(edge).name AS rel, $^.entity.name AS tail;"
            ),
        ]
        collected: List[List[Any]] = []
        for nql in queries:
            res = database.session.execute(nql)
            if not res.is_succeeded():
                raise RuntimeError(f"NebulaGraph 邻居检索失败: {res.error_msg()}")
            if self._parse_result:
                collected.extend(self._parse_result(res))
        return collected

    def _lookup_entity_range(
        self, database: Any, lo: str | None, hi: str | None, depth: int = 0
    ) -> List[List[Any]]:
        if lo == "":
            cond = f"entity.name < '{self._escape_nql_literal(hi or '')}'"
        elif hi is None:
            cond = f"entity.name >= '{self._escape_nql_literal(lo or '')}'"
        else:
            cond = (
                f"entity.name >= '{self._escape_nql_literal(lo or '')}' "
                f"AND entity.name < '{self._escape_nql_literal(hi)}'"
            )
        res = database.session.execute(
            f"LOOKUP ON entity WHERE {cond} YIELD entity.name AS name;"
        )
        if res.is_succeeded():
            return list(self._parse_result(res) if self._parse_result else [])

        err_msg = res.error_msg()
        if (
            self._is_storage_memory_error(err_msg)
            and depth < 4
            and lo
            and hi
            and len(lo) == 1
            and len(hi) == 1
            and ord(hi) - ord(lo) > 1
        ):
            mid = chr((ord(lo) + ord(hi)) // 2)
            return self._lookup_entity_range(database, lo, mid, depth + 1) + self._lookup_entity_range(
                database, mid, hi, depth + 1
            )
        raise RuntimeError(f"NebulaGraph 实体目录查询失败: {err_msg}")

    def _list_entities_via_lookup(self, database: Any, space_id: int) -> List[str]:
        rows: List[List[Any]] = []
        bounds = self._ENTITY_RANGE_BOUNDS
        for idx in range(len(bounds) - 1):
            rows.extend(self._lookup_entity_range(database, bounds[idx], bounds[idx + 1]))
        names: List[str] = []
        seen: set[str] = set()
        for row in rows:
            if not row:
                continue
            name = str(row[0]).strip()
            if name and name not in seen:
                seen.add(name)
                names.append(name)
        logger.info("NebulaGraph 实体目录分桶回退查询成功: space_id=%s count=%s", space_id, len(names))
        return names

    def _list_entities_op(self, database: Any, space_id: int) -> List[str]:
        space_name = self._resolve_space_name(space_id)
        self._use_space_checked(database, space_id, space_name)
        result = database.session.execute(
            "MATCH (v:entity) RETURN v.entity.name AS name"
        )
        if not result.is_succeeded():
            err_msg = result.error_msg()
            if self._is_storage_memory_error(err_msg):
                logger.warning("NebulaGraph 实体全表扫描触发内存保护(%s)，切换索引分桶查询: space_id=%s", err_msg, space_id)
                return self._list_entities_via_lookup(database, space_id)
            raise RuntimeError(f"NebulaGraph 实体目录查询失败: {err_msg}")

        rows = self._parse_result(result) if self._parse_result else []
        names = []
        seen = set()
        for row in rows:
            if not row:
                continue
            name = str(row[0]).strip()
            if name and name not in seen:
                seen.add(name)
                names.append(name)
        return names

    def _list_triples_via_go(self, database: Any, space_id: int, limit: int) -> List[List[str]]:
        names = self._list_entities_op(database, space_id)
        vids = list(dict.fromkeys(self.entity_vid(name) for name in names if name))
        triples: List[List[str]] = []
        seen: set[Tuple[str, str, str]] = set()
        idx = 0
        batch_size = 120
        while idx < len(vids) and (limit <= 0 or len(triples) < limit):
            chunk = vids[idx : idx + batch_size]
            vid_list = ", ".join(f"'{self._escape_nql_literal(v)}'" for v in chunk)
            nql = (
                f"GO FROM {vid_list} OVER relation "
                f"YIELD $^.entity.name AS s, properties(edge).name AS p, $$.entity.name AS o;"
            )
            res = database.session.execute(nql)
            if not res.is_succeeded():
                err_msg = res.error_msg()
                if self._is_storage_memory_error(err_msg) and batch_size > 30:
                    batch_size = max(30, batch_size // 2)
                    continue
                raise RuntimeError(f"NebulaGraph 三元组目录查询失败: {err_msg}")
            rows = self._parse_result(res) if self._parse_result else []
            for row in rows:
                cleaned = self._clean_row(row)
                if len(cleaned) >= 3:
                    item = cleaned[:3]
                    key = (item[0], item[1], item[2])
                    if key not in seen:
                        seen.add(key)
                        triples.append(item)
                        if limit > 0 and len(triples) >= limit:
                            break
            idx += len(chunk)
        logger.info("NebulaGraph 三元组分批 GO 查询成功: space_id=%s count=%s", space_id, len(triples))
        return triples

    def search(self, entity_name: str, relation: str | None, space_id: int) -> List[List[str]]:
        space_name = self._resolve_space_name(space_id)

        def _op(database: Any) -> List[List[str]]:
            self._use_space_checked(database, space_id, space_name)
            escaped_entity = self._escape_nql_literal(entity_name)
            if relation is None:
                ngql = (
                    f"MATCH (v1:entity{{name: '{escaped_entity}'}})-[e:relation]->(v2:entity) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail "
                    f"UNION "
                    f"MATCH (v1:entity)-[e:relation]->(v2:entity{{name: '{escaped_entity}'}}) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail"
                )
            else:
                escaped_rel = self._escape_nql_literal(relation)
                ngql = (
                    f"MATCH (v1:entity{{name: '{escaped_entity}'}})-[e:relation{{name: '{escaped_rel}'}}]->(v2:entity) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail "
                    f"UNION "
                    f"MATCH (v1:entity)-[e:relation{{name: '{escaped_rel}'}}]->(v2:entity{{name: '{escaped_entity}'}}) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail"
                )

            result = database.session.execute(ngql)
            if not result.is_succeeded():
                err_msg = result.error_msg()
                if self._is_storage_memory_error(err_msg):
                    logger.warning("NebulaGraph 邻居 MATCH 触发内存保护(%s)，切换 GO 查询: entity=%s", err_msg, entity_name)
                    rows = self._search_via_go(database, entity_name, relation)
                else:
                    raise RuntimeError(f"NebulaGraph 邻居检索失败: {err_msg}")
            else:
                rows = self._parse_result(result) if self._parse_result else []

            unique_rows: List[List[str]] = []
            seen = set()
            for row in rows:
                cleaned = self._clean_row(row)
                row_tuple = tuple(cleaned)
                if row_tuple not in seen:
                    seen.add(row_tuple)
                    unique_rows.append(cleaned)
            return unique_rows

        return self._run_with_reconnect(_op)

    def search_batch(
        self,
        entity_names: Sequence[str],
        relation: str | None = None,
        space_id: int | None = None,
    ) -> List[List[str]]:
        """批量合并多实体一跳正反向邻居查询（每批最多 20 个 vid，仅发 2 条 GO 语句）。"""
        deduped = list(dict.fromkeys(str(n).strip() for n in (entity_names or []) if n and str(n).strip()))
        if not deduped:
            return []
        if len(deduped) == 1:
            return self.search(deduped[0], relation, space_id if space_id is not None else self.settings.default_space_id)
        target_space = space_id if space_id is not None else self.settings.default_space_id
        space_name = self._resolve_space_name(target_space)
        vids = list(dict.fromkeys(self.entity_vid(name) for name in deduped))
        where_clause = ""
        if relation is not None:
            escaped_rel = self._escape_nql_literal(relation)
            where_clause = f" WHERE properties(edge).name == '{escaped_rel}'"

        def _op(database: Any) -> List[List[str]]:
            self._use_space_checked(database, target_space, space_name)
            unique_rows: List[List[str]] = []
            seen: set[Tuple[str, str, str]] = set()
            batch_size = 20
            for idx in range(0, len(vids), batch_size):
                chunk = vids[idx : idx + batch_size]
                vid_list = ", ".join(f"'{self._escape_nql_literal(v)}'" for v in chunk)
                queries = (
                    f"GO FROM {vid_list} OVER relation{where_clause} "
                    f"YIELD $^.entity.name AS head, properties(edge).name AS rel, $$.entity.name AS tail;",
                    f"GO FROM {vid_list} OVER relation REVERSELY{where_clause} "
                    f"YIELD $$.entity.name AS head, properties(edge).name AS rel, $^.entity.name AS tail;",
                )
                for nql in queries:
                    res = database.session.execute(nql)
                    if not res.is_succeeded():
                        raise RuntimeError(f"NebulaGraph 批量邻居检索失败: {res.error_msg()}")
                    rows = self._parse_result(res) if self._parse_result else []
                    for row in rows:
                        cleaned = self._clean_row(row)
                        if len(cleaned) >= 3:
                            triple = cleaned[:3]
                            key = (triple[0], triple[1], triple[2])
                            if key not in seen:
                                seen.add(key)
                                unique_rows.append(triple)
            return unique_rows

        return self._run_with_reconnect(_op)

    def list_entities(self, space_id: int) -> List[str]:
        self._resolve_space_name(space_id)
        return self._run_with_reconnect(lambda database: self._list_entities_op(database, space_id))

    def list_triples(self, space_id: int, limit: int = 5000) -> List[List[str]]:
        space_name = self._resolve_space_name(space_id)

        def _op(database: Any) -> List[List[str]]:
            self._use_space_checked(database, space_id, space_name)
            result = database.session.execute(
                f"MATCH (v1:entity)-[e:relation]->(v2:entity) "
                f"RETURN v1.entity.name AS s, e.name AS p, v2.entity.name AS o LIMIT {int(limit)}"
            )
            if not result.is_succeeded():
                err_msg = result.error_msg()
                if self._is_storage_memory_error(err_msg):
                    logger.warning("NebulaGraph 三元组全表扫描触发内存保护(%s)，切换分批 GO 查询: space_id=%s", err_msg, space_id)
                    return self._list_triples_via_go(database, space_id, int(limit))
                raise RuntimeError(f"NebulaGraph 三元组目录查询失败: {err_msg}")

            rows = self._parse_result(result) if self._parse_result else []
            triples: List[List[str]] = []
            for row in rows:
                cleaned = self._clean_row(row)
                if len(cleaned) >= 3:
                    triples.append(cleaned[:3])
            return triples

        return self._run_with_reconnect(_op)

    def upsert_triples(
        self,
        space_id: int,
        triples: Sequence[Tuple[str, str, str]],
    ) -> Dict[str, Any]:
        writable = getattr(self.settings, "writable_space_ids", frozenset({3}))
        if int(space_id) not in writable:
            raise PermissionError(f"图空间 space_id={space_id} 为只读空间，拒绝写入")
        space_name = self._resolve_space_name(space_id)
        if not triples:
            return {
                "insertedVertices": 0,
                "insertedEdges": 0,
                "skippedDuplicates": 0,
                "failedItems": [],
                "affectedEntities": [],
            }

        def _op(database: Any) -> Dict[str, Any]:
            self._use_space_checked(database, space_id, space_name)

            vid_to_name: Dict[str, str] = {}
            resolved_items: List[Tuple[str, str, str, str, str]] = []
            for head, rel, tail in triples:
                h_vid = self.entity_vid(head)
                t_vid = self.entity_vid(tail)
                vid_to_name.setdefault(h_vid, head)
                vid_to_name.setdefault(t_vid, tail)
                resolved_items.append((head, rel, tail, h_vid, t_vid))

            # 1) 查询目标顶点是否已存在，避免重复计入 insertedVertices
            existing_vids: set[str] = set()
            all_vids = list(vid_to_name.keys())
            batch_size = 50
            for start in range(0, len(all_vids), batch_size):
                chunk = all_vids[start : start + batch_size]
                vid_list = ", ".join(f"'{self._escape_nql_literal(v)}'" for v in chunk)
                fetch_nql = f"FETCH PROP ON entity {vid_list} YIELD id(vertex) AS vid;"
                fetch_res = database.session.execute(fetch_nql)
                if not fetch_res.is_succeeded():
                    raise RuntimeError(f"NebulaGraph 顶点预检失败: {fetch_res.error_msg()}")
                for row in (self._parse_result(fetch_res) if self._parse_result else []):
                    if row and str(row[0]).strip():
                        existing_vids.add(str(row[0]).strip())

            # 2) 按唯一出边起点查询已有出边关系及最大 @rank，防止同实体对多关系覆写
            existing_edges: Dict[Tuple[str, str], set[str]] = {}
            max_rank_by_pair: Dict[Tuple[str, str], int] = {}
            src_vids = list(dict.fromkeys(item[3] for item in resolved_items))
            for start in range(0, len(src_vids), batch_size):
                chunk = src_vids[start : start + batch_size]
                src_list = ", ".join(f"'{self._escape_nql_literal(v)}'" for v in chunk)
                go_nql = (
                    f"GO FROM {src_list} OVER relation "
                    f"YIELD src(edge) AS src_vid, dst(edge) AS dst_vid, properties(edge).name AS rel, rank(edge) AS r;"
                )
                go_res = database.session.execute(go_nql)
                if not go_res.is_succeeded():
                    raise RuntimeError(f"NebulaGraph 边 rank 预检失败: {go_res.error_msg()}")
                for row in (self._parse_result(go_res) if self._parse_result else []):
                    if len(row) < 4:
                        continue
                    s_vid = str(row[0]).strip()
                    d_vid = str(row[1]).strip()
                    rel_name = str(row[2]).strip()
                    try:
                        rank_val = int(row[3])
                    except (TypeError, ValueError):
                        rank_val = 0
                    pair = (s_vid, d_vid)
                    existing_edges.setdefault(pair, set()).add(rel_name)
                    prev_max = max_rank_by_pair.get(pair, -1)
                    if rank_val > prev_max:
                        max_rank_by_pair[pair] = rank_val

            # 3) 过滤库内已存在完全相同三元组，并计算新边 @rank = max_rank + 1
            pending_edges: List[Tuple[str, str, str, str, str, int]] = []
            skipped_duplicates = 0
            needed_vids: Dict[str, str] = {}
            affected_entities: List[str] = []
            affected_seen: set[str] = set()

            for head, rel, tail, h_vid, t_vid in resolved_items:
                pair = (h_vid, t_vid)
                known_rels = existing_edges.setdefault(pair, set())
                if rel in known_rels:
                    skipped_duplicates += 1
                    continue
                next_rank = max_rank_by_pair.get(pair, -1) + 1
                max_rank_by_pair[pair] = next_rank
                known_rels.add(rel)
                pending_edges.append((head, rel, tail, h_vid, t_vid, next_rank))
                if h_vid not in existing_vids:
                    needed_vids.setdefault(h_vid, head)
                if t_vid not in existing_vids:
                    needed_vids.setdefault(t_vid, tail)
                for ent in (head, tail):
                    if ent not in affected_seen:
                        affected_seen.add(ent)
                        affected_entities.append(ent)

            if not pending_edges:
                return {
                    "insertedVertices": 0,
                    "insertedEdges": 0,
                    "skippedDuplicates": skipped_duplicates,
                    "failedItems": [],
                    "affectedEntities": [],
                }

            # 4) 分批安全写入缺失顶点（INSERT VERTEX IF NOT EXISTS，不覆盖已有属性）
            new_vertex_items = list(needed_vids.items())
            inserted_vertices = 0
            for start in range(0, len(new_vertex_items), batch_size):
                chunk = new_vertex_items[start : start + batch_size]
                values = ", ".join(
                    f"'{self._escape_nql_literal(vid)}':('{self._escape_nql_literal(name)}')"
                    for vid, name in chunk
                )
                v_nql = f"INSERT VERTEX IF NOT EXISTS entity(name) VALUES {values};"
                v_res = database.session.execute(v_nql)
                if not v_res.is_succeeded():
                    raise RuntimeError(f"NebulaGraph 写入顶点失败: {v_res.error_msg()}")
                inserted_vertices += len(chunk)

            # 5) 分批写入边；若批次异常先检查是否逐条局部语法问题，连接问题仍抛 RuntimeError 触发 503
            inserted_edges = 0
            failed_items: List[Dict[str, str]] = []
            for start in range(0, len(pending_edges), batch_size):
                chunk = pending_edges[start : start + batch_size]
                clauses = [
                    f"'{self._escape_nql_literal(h_vid)}'->'{self._escape_nql_literal(t_vid)}'@{rank}:('{self._escape_nql_literal(rel)}')"
                    for _, rel, _, h_vid, t_vid, rank in chunk
                ]
                e_nql = f"INSERT EDGE IF NOT EXISTS relation(name) VALUES {', '.join(clauses)};"
                e_res = database.session.execute(e_nql)
                if e_res.is_succeeded():
                    inserted_edges += len(chunk)
                    continue
                err_msg = e_res.error_msg() or "写入边失败"
                lower_err = err_msg.lower()
                if (
                    "session" in lower_err
                    or "connection" in lower_err
                    or "timeout" in lower_err
                    or "broken pipe" in lower_err
                    or "eof" in lower_err
                    or "socket" in lower_err
                ):
                    raise RuntimeError(f"NebulaGraph 写入边连接异常: {err_msg}")
                for head, rel, tail, h_vid, t_vid, rank in chunk:
                    single_nql = (
                        f"INSERT EDGE IF NOT EXISTS relation(name) VALUES "
                        f"'{self._escape_nql_literal(h_vid)}'->'{self._escape_nql_literal(t_vid)}'@{rank}:('{self._escape_nql_literal(rel)}');"
                    )
                    single_res = database.session.execute(single_nql)
                    if single_res.is_succeeded():
                        inserted_edges += 1
                    else:
                        failed_items.append(
                            {
                                "subject": head,
                                "predicate": rel,
                                "object": tail,
                                "reason": single_res.error_msg() or err_msg,
                            }
                        )

            return {
                "insertedVertices": inserted_vertices,
                "insertedEdges": inserted_edges,
                "skippedDuplicates": skipped_duplicates,
                "failedItems": failed_items,
                "affectedEntities": affected_entities,
            }

        # 写路径串行保护：防止并发预检 max_rank 算出重复 @rank 导致边静默丢弃
        with self._write_lock:
            return self._run_with_reconnect(_op)

    def close(self) -> None:
        self._reset_database()

    @staticmethod
    def _clean_row(row: Sequence[Any]) -> List[str]:
        values = list(row)
        if len(values) < 3:
            return [str(value) for value in values]
        return [str(values[0]), str(values[1]), str(values[2])]
