from __future__ import annotations

import logging
import socket
import sys
import threading
from typing import Any, Callable, Dict, List, Sequence, TypeVar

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

    def _reset_database(self) -> None:
        with self._lock:
            if self._database is not None:
                try:
                    self._database.close()
                except Exception:
                    pass
                finally:
                    self._database = None

    def _resolve_space_name(self, space_id: int) -> str:
        if self._space_dict is None:
            self._load_nebula_module()
        space_map = self._space_dict or {}
        if space_id not in space_map:
            raise ValueError(f"未知的 NebulaGraph 图空间 ID: {space_id}")
        return space_map[space_id]

    def _run_with_reconnect(self, operation: Callable[[Any], T]) -> T:
        with self._lock:
            for attempt in range(2):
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
                raise RuntimeError(f"NebulaGraph 邻居检索失败: {result.error_msg()}")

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

    def list_entities(self, space_id: int) -> List[str]:
        space_name = self._resolve_space_name(space_id)

        def _op(database: Any) -> List[str]:
            self._use_space_checked(database, space_id, space_name)
            result = database.session.execute(
                "MATCH (v:entity) RETURN v.entity.name AS name"
            )
            if not result.is_succeeded():
                raise RuntimeError(f"NebulaGraph 实体目录查询失败: {result.error_msg()}")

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

        return self._run_with_reconnect(_op)

    def list_triples(self, space_id: int, limit: int = 5000) -> List[List[str]]:
        space_name = self._resolve_space_name(space_id)

        def _op(database: Any) -> List[List[str]]:
            self._use_space_checked(database, space_id, space_name)
            result = database.session.execute(
                f"MATCH (v1:entity)-[e:relation]->(v2:entity) "
                f"RETURN v1.entity.name AS s, e.name AS p, v2.entity.name AS o LIMIT {int(limit)}"
            )
            if not result.is_succeeded():
                raise RuntimeError(f"NebulaGraph 三元组目录查询失败: {result.error_msg()}")

            rows = self._parse_result(result) if self._parse_result else []
            triples: List[List[str]] = []
            for row in rows:
                cleaned = self._clean_row(row)
                if len(cleaned) >= 3:
                    triples.append(cleaned[:3])
            return triples

        return self._run_with_reconnect(_op)

    def close(self) -> None:
        self._reset_database()

    @staticmethod
    def _clean_row(row: Sequence[Any]) -> List[str]:
        values = list(row)
        if len(values) < 3:
            return [str(value) for value in values]
        return [str(values[0]), str(values[1]), str(values[2])]
