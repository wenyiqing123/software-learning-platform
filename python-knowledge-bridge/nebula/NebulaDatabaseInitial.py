# -*- coding: utf-8 -*-
import time
import os
# 导入你编写的数据库工具类
from nebula_tool import nebula_database


def setup_space_and_schema(db):
    """
    初始化图空间、Tag、Edge和索引
    """
    print("开始检查并创建图空间 [air_ticket]...")

    # 1. 创建图空间。
    # 因为你的工具类中 vid 经过 murmur64 后转为了字符串 (str(h_vid))，
    # 所以这里的 vid_type 需要设置为 FIXED_STRING。
    create_space_nql = """
    CREATE SPACE IF NOT EXISTS air_ticket (partition_num=10, replica_factor=1, vid_type=FIXED_STRING(64));
    """
    db.session.execute(create_space_nql)

    # NebulaGraph 创建 Space 后需要等待几个心跳周期来同步信息
    print("图空间创建命令已发送，等待 10 秒以同步架构...")
    time.sleep(10)

    # 2. 切换到新建的图空间
    db.session.execute("USE air_ticket;")
    print("已切换至 air_ticket 空间。开始创建 Tag 和 Edge...")

    # 3. 创建实体点 (Tag) 和 关系边 (Edge)
    db.session.execute("CREATE TAG IF NOT EXISTS entity(name string);")
    db.session.execute("CREATE EDGE IF NOT EXISTS relation(name string);")

    # NebulaGraph 创建 Tag/Edge 后同样需要等待同步
    print("Tag 和 Edge 创建完成，等待 10 秒以同步...")
    time.sleep(10)

    # 4. 创建原生索引 (重要！)
    # 你的 insert 函数中使用了 MATCH 语句来查询 rank：
    # MATCH (v:entity{name: 'xx'})-[e:relation]-(v2:entity{name: 'yy'})
    # 在 Nebula 3.x 中，基于属性过滤必须要有对应的索引。对于变长 string，需要指定最大索引长度。
    print("开始创建索引...")
    db.session.execute("CREATE TAG INDEX IF NOT EXISTS entity_name_index ON entity(name(256));")
    db.session.execute("CREATE EDGE INDEX IF NOT EXISTS relation_name_index ON relation(name(256));")

    print("索引创建完成，等待最后 10 秒以同步并构建索引...")
    time.sleep(10)

    # 重建索引（确保已存在的少量数据也能被索引，新建空库时执行此步骤更稳妥）
    db.session.execute("REBUILD TAG INDEX entity_name_index;")
    db.session.execute("REBUILD EDGE INDEX relation_name_index;")
    print("=== 图空间初始化完成 ===")


def insert_data_from_file(db, filepath, space_id=3):
    """
    读取 txt 文件并逐行插入数据
    """
    if not os.path.exists(filepath):
        print(f"错误: 找不到数据文件 {filepath}")
        return

    success_cnt = 0
    fail_cnt = 0

    print(f"开始从 {filepath} 插入数据...")
    with open(filepath, 'r', encoding='utf-8') as f:
        for line in f:
            line = line.strip()
            if not line:
                continue

            parts = line.split(',')
            if len(parts) == 3:
                h_entity, relation, t_entity = parts
                try:
                    # 调用你的 insert 方法
                    db.insert(h_entity=h_entity, relation=relation, t_entity=t_entity, space_id=space_id)
                    print(f"成功插入: {h_entity} -[{relation}]-> {t_entity}")
                    success_cnt += 1
                except Exception as e:
                    print(f"插入异常 {line}: {e}")
                    fail_cnt += 1
            else:
                print(f"跳过格式不规范的数据行: {line}")
                fail_cnt += 1

    print(f"=== 插入完成 ===")
    print(f"成功插入: {success_cnt} 条")
    print(f"失败/跳过: {fail_cnt} 条")


if __name__ == "__main__":
    # 配置数据库连接信息
    NEBULA_IP = "192.168.1.14"  # 请根据实际情况修改
    NEBULA_PORT = 9669
    DATA_FILE = "air_ticket_data.txt"  # 你的三元组数据文件

    # 1. 实例化数据库工具
    print("正在连接 NebulaGraph...")
    db = nebula_database(ip=NEBULA_IP, port=NEBULA_PORT)

    # 2. 初始化空间和架构（如果是第一次运行，非常必要）
    setup_space_and_schema(db)

    # 3. 插入数据
    insert_data_from_file(db, filepath=DATA_FILE, space_id=3)

    # 4. 释放资源
    db.close()