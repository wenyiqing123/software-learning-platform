# #导入kg.txt到nebula
#
# # CREATE SPACE air_ticket_kg (partition_num=10, replica_factor=1, vid_type=FIXED_STRING(64));
# #
# # CREATE TAG entity(name string);
# # CREATE EDGE relation(name string);
# # CREATE TAG INDEX entity_name_index ON entity(name(64));
# # REBUILD TAG INDEX entity_name_index;
#
# # -*- coding: utf-8 -*-
# import ast
# import time
# from NebulaDatabase import nebula_database  # 确保 NebulaDatabase.py 在同级目录
#
#
# def import_kg_from_list_file(file_path):
#     # 初始化数据库连接，请修改为你的实际 IP
#     db = nebula_database(ip="192.168.1.14", account="root", password="nebula")
#
#     print(f"正在读取文件: {file_path}")
#     count = 0
#     start_time = time.time()
#
#     try:
#         with open(file_path, 'r', encoding='utf-8') as f:
#             for line in f:
#                 line = line.strip()
#                 if not line:
#                     continue
#
#                 try:
#                     # 将字符串格式的列表 ['a', 'b', 'c'] 转换为真正的 Python 列表
#                     triple = ast.literal_eval(line)
#
#                     if len(triple) == 3:
#                         h_entity, relation, t_entity = triple
#
#                         # 执行插入逻辑
#                         # space_id=1 对应你代码中的 "mechanical_kg"
#                         db.insert(h_entity, relation, t_entity, space_id=1)
#
#                         count += 1
#                         if count % 10 == 0:
#                             print(f"已成功插入 {count} 条三元组...")
#                     else:
#                         print(f"格式不符，跳过行: {line}")
#                 except Exception as e:
#                     print(f"解析/插入失败行 {line}: {e}")
#
#     finally:
#         db.session.release()
#         print("数据库连接已释放。")
#
#     end_time = time.time()
#     print(f"--- 导入完成 ---")
#     print(f"总计插入: {count} 条数据")
#     print(f"总耗时: {end_time - start_time:.2f} 秒")
#
#
# if __name__ == "__main__":
#     # 确保此路径下有你的 kg.txt
#     import_kg_from_list_file("../dataset/kg.txt")