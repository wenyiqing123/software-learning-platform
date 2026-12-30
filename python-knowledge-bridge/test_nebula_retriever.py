from __future__ import annotations

import unittest
from typing import Any, Callable, List

from config import Settings
from nebula_retriever import NebulaRetriever


class FakeResultSet:
    def __init__(self, succeeded: bool = True, rows: List[List[Any]] | None = None, error_msg: str = ""):
        self._succeeded = succeeded
        self._rows = rows or []
        self._error_msg = error_msg

    def is_succeeded(self) -> bool:
        return self._succeeded

    def error_msg(self) -> str:
        return self._error_msg

    def rows(self) -> List[List[Any]]:
        return self._rows


class FakeSession:
    def __init__(self, handler: Callable[[str], FakeResultSet]):
        self._handler = handler
        self.executed_queries: List[str] = []

    def execute(self, nql: str) -> FakeResultSet:
        self.executed_queries.append(nql)
        return self._handler(nql)


class FakeDatabase:
    def __init__(self, handler: Callable[[str], FakeResultSet]):
        self.session = FakeSession(handler)
        self.closed = False

    def close(self) -> None:
        self.closed = True


def make_retriever() -> NebulaRetriever:
    retriever = NebulaRetriever(Settings.from_env())
    retriever._parse_result = lambda result: result.rows()
    retriever._space_dict = {1: "air_ticket", 2: "textbook_ch3_pptx"}
    return retriever


class NebulaRetrieverTests(unittest.TestCase):
    def test_list_entities_reconnects_once_when_session_missing(self):
        retriever = make_retriever()
        db_stale = FakeDatabase(
            lambda nql: FakeResultSet(succeeded=True)
            if nql.startswith("USE ")
            else FakeResultSet(
                succeeded=False,
                error_msg="Get sessionId[1796615635867591] failed: Session `1796615635867591' not found: Session not existed!",
            )
        )
        db_fresh = FakeDatabase(
            lambda nql: FakeResultSet(succeeded=True)
            if nql.startswith("USE ")
            else FakeResultSet(succeeded=True, rows=[["订票"], ["退票"], ["订票"]])
        )

        created = [db_stale, db_fresh]
        ensure_calls = 0

        def fake_ensure():
            nonlocal ensure_calls
            if retriever._database is None:
                ensure_calls += 1
                retriever._database = created.pop(0)
            return retriever._database

        retriever._ensure_database = fake_ensure  # type: ignore[method-assign]

        entities = retriever.list_entities(space_id=2)

        self.assertEqual(entities, ["订票", "退票"])
        self.assertEqual(ensure_calls, 2)
        self.assertTrue(db_stale.closed)
        self.assertIs(retriever._database, db_fresh)

    def test_search_reconnects_on_use_failure_and_broken_pipe_and_deduplicates(self):
        # 1) USE 失败触发重连
        retriever1 = make_retriever()
        db1_stale = FakeDatabase(
            lambda nql: FakeResultSet(
                succeeded=False,
                error_msg="Session `1796615635867591' not found: Session not existed!",
            )
        )
        db1_fresh = FakeDatabase(
            lambda nql: FakeResultSet(succeeded=True)
            if nql.startswith("USE ")
            else FakeResultSet(
                succeeded=True,
                rows=[
                    ["订票", "说明", "旅客订票操作"],
                    ["订票", "说明", "旅客订票操作"],
                    ["旅客", "动作", "订票"],
                ],
            )
        )
        pool1 = [db1_stale, db1_fresh]
        retriever1._ensure_database = lambda: setattr(retriever1, "_database", retriever1._database or pool1.pop(0)) or retriever1._database  # type: ignore[method-assign]

        rows1 = retriever1.search(entity_name="O'Brien\\订票", relation=None, space_id=2)
        self.assertEqual(
            rows1,
            [["订票", "说明", "旅客订票操作"], ["旅客", "动作", "订票"]],
        )
        self.assertTrue(db1_stale.closed)
        self.assertIn("O\\'Brien\\\\订票", db1_fresh.session.executed_queries[1])

        # 2) MATCH 抛出 OSError("Broken pipe") 触发重连
        retriever2 = make_retriever()

        def pipe_handler(nql: str) -> FakeResultSet:
            if nql.startswith("USE "):
                return FakeResultSet(succeeded=True)
            raise OSError("Broken pipe")

        db2_stale = FakeDatabase(pipe_handler)
        db2_fresh = FakeDatabase(
            lambda nql: FakeResultSet(succeeded=True)
            if nql.startswith("USE ")
            else FakeResultSet(succeeded=True, rows=[["订票", "包含", "确认余票"]])
        )
        pool2 = [db2_stale, db2_fresh]
        retriever2._ensure_database = lambda: setattr(retriever2, "_database", retriever2._database or pool2.pop(0)) or retriever2._database  # type: ignore[method-assign]

        rows2 = retriever2.search(entity_name="订票", relation="包含", space_id=2)
        self.assertEqual(rows2, [["订票", "包含", "确认余票"]])
        self.assertTrue(db2_stale.closed)

    def test_list_triples_reconnects_once_on_failure(self):
        retriever = make_retriever()
        db_stale = FakeDatabase(
            lambda nql: FakeResultSet(succeeded=True)
            if nql.startswith("USE ")
            else FakeResultSet(succeeded=False, error_msg="Session timeout")
        )
        db_fresh = FakeDatabase(
            lambda nql: FakeResultSet(succeeded=True)
            if nql.startswith("USE ")
            else FakeResultSet(succeeded=True, rows=[["需求分析", "包含", "用例图"]])
        )
        pool = [db_stale, db_fresh]
        retriever._ensure_database = lambda: setattr(retriever, "_database", retriever._database or pool.pop(0)) or retriever._database  # type: ignore[method-assign]

        triples = retriever.list_triples(space_id=1, limit=100)
        self.assertEqual(triples, [["需求分析", "包含", "用例图"]])
        self.assertTrue(db_stale.closed)
        self.assertIn("LIMIT 100", db_fresh.session.executed_queries[1])

    def test_retries_only_once_on_consecutive_failures_and_clears_database(self):
        retriever = make_retriever()
        attempts = 0
        created: List[FakeDatabase] = []

        def failing_ensure():
            nonlocal attempts
            if retriever._database is None:
                attempts += 1
                db = FakeDatabase(
                    lambda nql: FakeResultSet(succeeded=True)
                    if nql.startswith("USE ")
                    else FakeResultSet(succeeded=False, error_msg="Session still dead")
                )
                created.append(db)
                retriever._database = db
            return retriever._database

        retriever._ensure_database = failing_ensure  # type: ignore[method-assign]

        with self.assertRaises(RuntimeError) as ctx:
            retriever.list_entities(space_id=2)

        self.assertIn("Session still dead", str(ctx.exception))
        self.assertEqual(attempts, 2)
        self.assertTrue(all(db.closed for db in created))
        self.assertIsNone(retriever._database)

    def test_invalid_space_id_and_connection_error_fail_fast_without_retry(self):
        retriever = make_retriever()
        ensure_calls = 0

        def unreachable_ensure():
            nonlocal ensure_calls
            ensure_calls += 1
            raise RuntimeError("NebulaGraph 未连接：localhost:9669")

        retriever._ensure_database = unreachable_ensure  # type: ignore[method-assign]

        # 非法 space_id 直接抛出 ValueError，不触发连接与重试
        with self.assertRaises(ValueError):
            retriever.list_entities(space_id=999)
        self.assertEqual(ensure_calls, 0)

        # 端口未连接直接失败不重试
        with self.assertRaises(RuntimeError) as ctx:
            retriever.list_entities(space_id=2)
        self.assertIn("NebulaGraph 未连接", str(ctx.exception))
        self.assertEqual(ensure_calls, 1)

    def test_storage_memory_exceeded_falls_back_to_bucketed_lookup_and_go_from(self):
        retriever = make_retriever()
        retriever._space_dict = {3: "multi_subject_kg"}

        def handler(nql: str) -> FakeResultSet:
            if nql.startswith("USE "):
                return FakeResultSet(succeeded=True)
            if nql.startswith("MATCH (v:entity) RETURN v.entity.name"):
                return FakeResultSet(succeeded=False, error_msg="StorageMemoryExceeded: (-3600)")
            if "LOOKUP ON entity WHERE entity.name < 'A'" in nql:
                return FakeResultSet(succeeded=True, rows=[["0-1规划"]])
            if "LOOKUP ON entity WHERE entity.name >= '软'" in nql:
                return FakeResultSet(succeeded=True, rows=[["软件测试"], ["软件工程"]])
            if nql.startswith("LOOKUP ON entity"):
                return FakeResultSet(succeeded=True, rows=[])
            if nql.startswith("MATCH (v1:entity)-[e:relation]->(v2:entity)"):
                return FakeResultSet(succeeded=False, error_msg="StorageMemoryExceeded: (-3600)")
            if nql.startswith("GO FROM ") and "OVER relation YIELD $^.entity.name AS s" in nql:
                return FakeResultSet(
                    succeeded=True,
                    rows=[
                        ["软件测试", "包含", "等价类划分"],
                        ["软件工程", "前置", "需求分析"],
                        ["软件测试", "包含", "等价类划分"],
                    ],
                )
            if nql.startswith("MATCH (v1:entity{name:"):
                return FakeResultSet(succeeded=False, error_msg="StorageMemoryExceeded: (-3600)")
            if "OVER relation REVERSELY WHERE properties(edge).name == '包含'" in nql:
                return FakeResultSet(succeeded=True, rows=[["测试方法", "包含", "等价类划分"]])
            if "OVER relation WHERE properties(edge).name == '包含'" in nql:
                return FakeResultSet(succeeded=True, rows=[["等价类划分", "包含", "边界值分析"]])
            return FakeResultSet(succeeded=True, rows=[])

        db = FakeDatabase(handler)
        ensure_calls = 0

        def ensure_once():
            nonlocal ensure_calls
            if retriever._database is None:
                ensure_calls += 1
                retriever._database = db
            return retriever._database

        retriever._ensure_database = ensure_once  # type: ignore[method-assign]

        entities = retriever.list_entities(space_id=3)
        self.assertEqual(entities, ["0-1规划", "软件测试", "软件工程"])

        triples = retriever.list_triples(space_id=3, limit=10)
        self.assertEqual(triples, [["软件测试", "包含", "等价类划分"], ["软件工程", "前置", "需求分析"]])

        neighbors = retriever.search(entity_name="等价类划分", relation="包含", space_id=3)
        self.assertEqual(
            neighbors,
            [["等价类划分", "包含", "边界值分析"], ["测试方法", "包含", "等价类划分"]],
        )
        self.assertEqual(ensure_calls, 1)

    def test_pooled_sessions_execute_concurrently_without_global_lock(self):
        import threading
        import time

        class PooledSession:
            def __init__(self, idx: int):
                self.idx = idx
                self.released = False

            def execute(self, nql: str) -> FakeResultSet:
                if nql.startswith("USE "):
                    return FakeResultSet(succeeded=True)
                time.sleep(0.15)
                return FakeResultSet(succeeded=True, rows=[[f"E{self.idx}", "相关", "目标"]])

            def release(self) -> None:
                self.released = True

        class PooledConnPool:
            def __init__(self):
                self.counter = 0
                self.lock = threading.Lock()

            def get_session(self, account: str, password: str) -> PooledSession:
                with self.lock:
                    self.counter += 1
                    return PooledSession(self.counter)

        class PooledDatabase:
            def __init__(self):
                self.account = "root"
                self.password = "nebula"
                self.connection_pool = PooledConnPool()
                self.session = None
                self.closed = False

            def close(self) -> None:
                self.closed = True

        retriever = make_retriever()
        pooled_db = PooledDatabase()
        retriever._ensure_database = lambda: pooled_db  # type: ignore[method-assign]

        results: List[List[List[str]]] = []
        r_lock = threading.Lock()

        def worker():
            res = retriever.search(entity_name="测试", relation=None, space_id=2)
            with r_lock:
                results.append(res)

        t0 = time.monotonic()
        threads = [threading.Thread(target=worker) for _ in range(3)]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        elapsed = time.monotonic() - t0

        self.assertEqual(len(results), 3)
        self.assertLess(elapsed, 0.35, f"pooled queries should run concurrently, got {elapsed:.3f}s")
        self.assertGreaterEqual(pooled_db.connection_pool.counter, 2)
        retriever.close()

    def test_pooled_non_connection_error_does_not_reset_global_pool(self):
        class PooledSession:
            def execute(self, nql: str) -> FakeResultSet:
                if nql.startswith("USE "):
                    return FakeResultSet(succeeded=True)
                raise RuntimeError("SyntaxError: invalid nGQL clause")

            def release(self) -> None:
                pass

        class PooledConnPool:
            def get_session(self, account: str, password: str) -> PooledSession:
                return PooledSession()

        class PooledDatabase:
            def __init__(self):
                self.account = "root"
                self.password = "nebula"
                self.connection_pool = PooledConnPool()
                self.session = None
                self.closed = False

            def close(self) -> None:
                self.closed = True

        retriever = make_retriever()
        pooled_db = PooledDatabase()
        retriever._ensure_database = lambda: pooled_db  # type: ignore[method-assign]

        with self.assertRaises(RuntimeError):
            retriever.search(entity_name="测试", relation=None, space_id=2)

        self.assertFalse(pooled_db.closed)
        retriever.close()

    def test_pool_semaphore_caps_concurrent_sessions(self):
        import threading
        import time

        active = 0
        max_active = 0
        stat_lock = threading.Lock()

        class PooledSession:
            def execute(self, nql: str) -> FakeResultSet:
                nonlocal active, max_active
                if nql.startswith("USE "):
                    return FakeResultSet(succeeded=True)
                with stat_lock:
                    active += 1
                    max_active = max(max_active, active)
                time.sleep(0.08)
                with stat_lock:
                    active -= 1
                return FakeResultSet(succeeded=True, rows=[["A", "关联", "B"]])

            def release(self) -> None:
                pass

        class PooledConnPool:
            def get_session(self, account: str, password: str) -> PooledSession:
                return PooledSession()

        class PooledDatabase:
            def __init__(self):
                self.account = "root"
                self.password = "nebula"
                self.connection_pool = PooledConnPool()
                self.session = None

            def close(self) -> None:
                pass

        settings = Settings.from_env()
        retriever = NebulaRetriever(settings)
        retriever._pool_size = 2
        retriever._pool_sem = threading.BoundedSemaphore(2)
        retriever._session_pool = __import__("queue").Queue(maxsize=2)
        retriever._parse_result = lambda result: result.rows()
        retriever._space_dict = {2: "textbook_ch3_pptx"}
        pooled_db = PooledDatabase()
        retriever._ensure_database = lambda: pooled_db  # type: ignore[method-assign]

        threads = [
            threading.Thread(target=lambda: retriever.search("A", None, 2))
            for _ in range(5)
        ]
        for t in threads:
            t.start()
        for t in threads:
            t.join()

        self.assertLessEqual(max_active, 2)
        retriever.close()

    def test_upsert_triples_serializes_concurrent_writes_for_distinct_ranks(self):
        import threading
        import time

        stored_edges: dict[tuple[str, str, int], str] = {}
        state_lock = threading.Lock()

        class PooledSession:
            def execute(self, nql: str) -> FakeResultSet:
                if nql.startswith("USE ") or nql.startswith("FETCH PROP") or nql.startswith("INSERT VERTEX"):
                    return FakeResultSet(succeeded=True)
                if nql.startswith("GO FROM "):
                    time.sleep(0.06)
                    with state_lock:
                        rows = [[s, d, rel, r] for (s, d, r), rel in stored_edges.items()]
                    return FakeResultSet(succeeded=True, rows=rows)
                if nql.startswith("INSERT EDGE"):
                    import re
                    for s, d, r, rel in re.findall(r"'([^']+)'->'([^']+)'@(\d+):\('([^']+)'\)", nql):
                        with state_lock:
                            stored_edges.setdefault((s, d, int(r)), rel)
                    return FakeResultSet(succeeded=True)
                return FakeResultSet(succeeded=True)

            def release(self) -> None:
                pass

        class PooledConnPool:
            def get_session(self, account: str, password: str) -> PooledSession:
                return PooledSession()

        class PooledDatabase:
            def __init__(self):
                self.account = "root"
                self.password = "nebula"
                self.connection_pool = PooledConnPool()
                self.session = None

            def close(self) -> None:
                pass

        retriever = make_retriever()
        retriever._space_dict = {3: "multi_subject_kg"}
        pooled_db = PooledDatabase()
        retriever._ensure_database = lambda: pooled_db  # type: ignore[method-assign]

        t1 = threading.Thread(target=lambda: retriever.upsert_triples(3, [("A", "前置于", "B")]))
        t2 = threading.Thread(target=lambda: retriever.upsert_triples(3, [("A", "验证", "B")]))
        t1.start()
        t2.start()
        t1.join()
        t2.join()

        self.assertEqual(set(stored_edges.values()), {"前置于", "验证"})
        self.assertEqual(len({rank for (_, _, rank) in stored_edges.keys()}), 2)
        retriever.close()

    def test_semantic_scorer_loads_model_once_under_concurrency(self):
        import sys
        import threading
        import time
        import types
        from unittest.mock import patch
        from scoring import SemanticScorer

        load_count = 0
        load_lock = threading.Lock()

        class FakeModel:
            def __init__(self, *args, **kwargs):
                nonlocal load_count
                time.sleep(0.05)
                with load_lock:
                    load_count += 1

        fake_st = types.ModuleType("sentence_transformers")
        fake_st.SentenceTransformer = FakeModel  # type: ignore[attr-defined]
        fake_st.util = object()  # type: ignore[attr-defined]

        scorer = SemanticScorer(Settings.from_env())
        with patch.dict(sys.modules, {"sentence_transformers": fake_st}):
            threads = [threading.Thread(target=scorer._ensure_model) for _ in range(4)]
            for t in threads:
                t.start()
            for t in threads:
                t.join()

        self.assertEqual(load_count, 1)


if __name__ == "__main__":
    unittest.main()
