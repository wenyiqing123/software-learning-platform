# -*- coding: utf-8 -*-
import time
from NebulaDatabase import nebula_database  # 确保 NebulaDatabase.py 在同级目录

def import_kg_from_csv_file(file_path, space_id=1):
    # 初始化数据库连接，请修改为你的实际 IP、账户和密码
    db = nebula_database(ip="localhost", account="root", password="nebula")

    print(f"正在读取文件: {file_path}，目标图空间 ID: {space_id}")
    count = 0
    start_time = time.time()

    try:
        with open(file_path, 'r', encoding='utf-8') as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue

                try:
                    # 核心逻辑：限制 maxsplit=2，防止长尾实体内部的逗号破坏结构
                    triple = line.split(',', 2)

                    # 确保刚好分割出 3 个元素 (头实体, 关系, 尾实体)
                    if len(triple) == 3:
                        h_entity, relation, t_entity = triple

                        # 去除首尾多余空格，保证数据纯净
                        h_entity = h_entity.strip()
                        relation = relation.strip()
                        t_entity = t_entity.strip()

                        # 执行插入逻辑，传入对应的 space_id
                        db.insert(h_entity, relation, t_entity, space_id=space_id)

                        count += 1
                        if count % 10 == 0:
                            print(f"已成功插入 {count} 条三元组...")
                    else:
                        print(f"⚠️ 格式不符，跳过该行: {line}")

                except Exception as e:
                    print(f"❌ 解析/插入失败行 [{line}]: 错误信息: {e}")

    finally:
        # 确保无论发生什么异常，最终都能释放数据库连接
        if hasattr(db, 'session') and db.session:
            db.session.release()
            print("数据库连接已释放。")

    end_time = time.time()
    print(f"--- 导入完成 ---")
    print(f"总计成功插入: {count} 条数据")
    print(f"总耗时: {end_time - start_time:.2f} 秒")

if __name__ == "__main__":
    # 指定你刚才转换好的标准格式文件路径
    # 空间 ID 已修改为 1 (对应 air_ticket)
    import_kg_from_csv_file("../dataset/导入数据库需要格式.txt", space_id=1)