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


if __name__ == "__main__":
    unittest.main()
