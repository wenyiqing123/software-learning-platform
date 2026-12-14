# -*- coding: utf-8 -*-
from nebula3.gclient.net import ConnectionPool
from nebula3.Config import Config
import ctypes
import time
import sys

space_dict = {1: "air_ticket", 2: "textbook_ch3_pptx", 3: "multi_subject_kg"}


def bytes_to_long(bytes_data):
    assert len(bytes_data) == 8
    return sum((b << (k * 8) for k, b in enumerate(bytes_data)))


def murmur64(data, seed=0xC70F6907):
    m = ctypes.c_uint64(0xC6A4A7935BD1E995).value
    r = ctypes.c_uint32(47).value
    MASK = ctypes.c_uint64(2 ** 64 - 1).value
    data_as_bytes = bytearray(data)
    seed = ctypes.c_uint64(seed).value
    h = seed ^ ((m * len(data_as_bytes)) & MASK)
    off = int(len(data_as_bytes) / 8) * 8
    for ll in range(0, off, 8):
        k = bytes_to_long(data_as_bytes[ll: ll + 8])
        k = (k * m) & MASK
        k = k ^ ((k >> r) & MASK)
        k = (k * m) & MASK
        h = h ^ k
        h = (h * m) & MASK
    l = len(data_as_bytes) & 7
    if l >= 7: h = h ^ (data_as_bytes[off + 6] << 48)
    if l >= 6: h = h ^ (data_as_bytes[off + 5] << 40)
    if l >= 5: h = h ^ (data_as_bytes[off + 4] << 32)
    if l >= 4: h = h ^ (data_as_bytes[off + 3] << 24)
    if l >= 3: h = h ^ (data_as_bytes[off + 2] << 16)
    if l >= 2: h = h ^ (data_as_bytes[off + 1] << 8)
    if l >= 1:
        h = h ^ data_as_bytes[off]
        h = (h * m) & MASK
    h = h ^ ((h >> r) & MASK)
    h = (h * m) & MASK
    h = h ^ ((h >> r) & MASK)
    return ctypes.c_long(h).value


def parse_Res(Resultset):
    """适配 Nebula 3.x 的解析函数"""
    res = []
    if not Resultset.is_succeeded():
        return res
    try:
        nums = Resultset.row_size()
        for i in range(nums):
            row_values = Resultset.row_values(i)
            clean_row = []
            for val in row_values:
                if val.is_string():
                    clean_row.append(val.as_string())
                elif val.is_int():
                    clean_row.append(val.as_int())
                elif val.is_double():
                    clean_row.append(val.as_double())
                else:
                    clean_row.append(str(val))
            res.append(clean_row)
        return res
    except:
        return []


class nebula_database(object):
    def close(self):
        """显式安全地释放资源"""
        try:
            if hasattr(self, 'session') and self.session is not None:
                self.session.release()
                self.session = None  # 设为 None 避免重复释放
            if hasattr(self, 'connection_pool') and self.connection_pool is not None:
                self.connection_pool.close()
                self.connection_pool = None
        except Exception as e:
            # 捕获释放时的异常，避免程序退出时报出难看的 Traceback
            pass
    def __del__(self):
        """析构函数：确保对象销毁时尝试释放资源"""
        self.close()

    def __init__(self, account="root", password="nebula", ip="localhost", port=9669, max_try=500):
        self.account = account
        self.password = password
        config = Config()
        config.max_connection_pool_size = 10
        self.connection_pool = ConnectionPool()

        # 尝试初始化连接池
        init_success = False
        while max_try > 0:
            try:
                if self.connection_pool.init([(ip, port)], config):
                    init_success = True
                    break
            except Exception as e:
                max_try -= 1
                if max_try % 100 == 0:
                    print(f"等待连接 Nebula... 剩余尝试次数: {max_try}")

        if not init_success:
            print("无法初始化连接池，请检查 NebulaGraph 服务状态。")
            sys.exit(1)

        # 获取 Session
        self.session = self.connection_pool.get_session(self.account, self.password)
        if not self.session:
            print("无法获取 Session，请检查账号密码。")
            sys.exit(1)

        self.result = []

    # def __init__(self, account="root", password="nebula", ip="192.168.1.14", port=9669, max_try=500):
    #     self.account = account
    #     self.password = password
    #     config = Config()
    #     config.max_connection_pool_size = 10
    #     self.connection_pool = ConnectionPool()
    #     while max_try:
    #         try:
    #             if self.connection_pool.init([(ip, port)], config):
    #                 break
    #         except:
    #             max_try -= 1
    #     self.session = self.connection_pool.get_session(self.account, self.password)
    #     self.result = []  # 初始化 result 属性

    def use_space(self, space_id):
        self.session.execute(f"USE {space_dict[space_id]}")

    # def get_all_neigh(self, entity_name, relation):
    #     """
    #     修改点：
    #     1. 使用 -- 连接符，不限路径方向
    #     2. 统一 RETURN 字段名
    #     """
    #     self.result = []
    #
    #     if relation is None:
    #         # 查询实体的所有邻居及其关系
    #         nGQL = f"MATCH (v:entity{{name: '{entity_name}'}})-[e:relation]-(v2) " \
    #                f"RETURN v.entity.name, e.name, v2.entity.name"
    #     else:
    #         # 精确查询实体的特定关系邻居
    #         nGQL = f"MATCH (v:entity{{name: '{entity_name}'}})-[e:relation{{name: '{relation}'}}]-(v2) " \
    #                f"RETURN v.entity.name, e.name, v2.entity.name"
    #
    #     # 执行单条语句即可获取所有方向的结果
    #     execution_res = self.session.execute(nGQL)
    #     self.result = parse_Res(execution_res)
    def get_all_neigh(self, entity_name, relation):
        self.result = []

        if relation is None:
            # 1. 实体作为头节点 (v1 -> v2)
            # 2. 实体作为尾节点 (v1 <- v2)
            # 使用 UNION 将两个有向查询的结果合并
            nGQL = (f"MATCH (v1:entity{{name: '{entity_name}'}})-[e:relation]->(v2:entity) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail "
                    f"UNION "
                    f"MATCH (v1:entity)-[e:relation]->(v2:entity{{name: '{entity_name}'}}) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail")
        else:
            nGQL = (f"MATCH (v1:entity{{name: '{entity_name}'}})-[e:relation{{name: '{relation}'}}]->(v2:entity) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail "
                    f"UNION "
                    f"MATCH (v1:entity)-[e:relation{{name: '{relation}'}}]->(v2:entity{{name: '{entity_name}'}}) "
                    f"RETURN v1.entity.name AS head, e.name AS rel, v2.entity.name AS tail")

        execution_res = self.session.execute(nGQL)

        # 此时数据库返回的结果已经绝对不会包含因为语法导致的虚假反向重复了
        raw_result = parse_Res(execution_res)

        # 保险起见的去重（防止原本数据库里就真的被你不小心插入了两条完全一样的物理边）
        unique_result = []
        seen = set()
        for row in raw_result:
            row_tuple = tuple(row)
            if row_tuple not in seen:
                seen.add(row_tuple)
                unique_result.append(row)

        self.result = unique_result

    def search(self, entity_name, relation=None, space_id=1):
        self.use_space(space_id=space_id)
        self.get_all_neigh(entity_name=entity_name, relation=relation)
        return self.result

    def insert(self, h_entity, relation, t_entity, space_id):
        # 1. 切换图空间
        self.use_space(space_id=space_id)

        # 2. 数据预处理：强制转为字符串，并转义单引号防止 NQL 语法断裂
        h_str = str(h_entity).replace("'", "\\'")
        r_str = str(relation).replace("'", "\\'")
        t_str = str(t_entity).replace("'", "\\'")

        # 3. 计算 VID (必须将输入转为 string 才能计算 bytes)
        h_vid = str(murmur64(bytes(str(h_entity), encoding="utf8")))
        t_vid = str(murmur64(bytes(str(t_entity), encoding="utf8")))

        # 4. 适配 v3 的 MATCH 语法获取 rank (防止同名边覆盖)
        search_nql = f"MATCH (v:entity{{name: '{h_str}'}})-[e:relation]-(v2:entity{{name: '{t_str}'}}) RETURN v.entity.name"
        execution_res = self.session.execute(search_nql)
        rank = execution_res.row_size() if execution_res.is_succeeded() else 0

        # 5. 构建符合 Nebula 3.x 规范的 NQL (VID 必须加引号)
        NQLs = [
            f"UPSERT VERTEX ON entity '{h_vid}' SET name = '{h_str}'",
            f"UPSERT VERTEX ON entity '{t_vid}' SET name = '{t_str}'",
            f"UPSERT EDGE on relation '{h_vid}' -> '{t_vid}'@{rank} SET name = '{r_str}'"
        ]

        # 6. 批量执行插入
        for nql in NQLs:
            res = self.session.execute(nql)
            if not res.is_succeeded():
                print(f"执行失败: {nql}")
                print(f"错误信息: {res.error_msg()}")
    # def insert(self, h_entity, relation, t_entity, space_id):
    #     self.use_space(space_id=space_id)
    #     h_vid = str(murmur64(bytes(h_entity, encoding="utf8")))
    #     t_vid = str(murmur64(bytes(t_entity, encoding="utf8")))
    #
    #     # 适配 v3 属性引用
    #     search_nql = f"MATCH (v:entity{{name: '{h_entity}'}})-[e:relation]-(v2:entity{{name: '{t_entity}'}}) RETURN v.entity.name"
    #     rank = self.session.execute(search_nql).row_size()
    #
    #     NQLs = [
    #         f"UPSERT VERTEX ON entity {h_vid} SET name = '{h_entity}'",
    #         f"UPSERT VERTEX ON entity {t_vid} SET name = '{t_entity}'",
    #         f"UPSERT EDGE on relation {h_vid} -> {t_vid}@{rank} SET name = '{relation}'",
    #         "REBUILD TAG INDEX entity_name_index",  # 请确保索引名与你数据库一致
    #         "REBUILD EDGE INDEX relation_name_index"
    #     ]
    #     for nql in NQLs:
    #         self.session.execute(nql)


if __name__ == "__main__":
    nebula_db = nebula_database()
    # 确保空间已切换
    # search_res = nebula_db.search(entity_name='灰铸铁', relation=None, space_id=1)
    new_res = nebula_db.search(entity_name='聚合关系', relation=None, space_id=1)
    print(len(new_res))
    print(f"查询结果: {new_res}")
    nebula_db.session.release()
