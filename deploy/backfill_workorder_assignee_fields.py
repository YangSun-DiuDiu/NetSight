# -*- coding: utf-8 -*-
"""
回填历史自动指派工单缺失的 repairer_name / dispatch_time。

背景：autoCreateFromEvent 命中告警接收人并自动绑定维修人时，旧逻辑只写 repairer_id，
未回填 repairer_name 与 dispatch_time。本脚本仅补齐存量脏数据：
  - repairer_name：按 repairer_id 关联 repairer.name 回填（仅当为空）；
  - dispatch_time：为空时用建单时间 create_time 兜底（自动指派发生在建单时刻）。

执行前先把命中工单全字段导出为可回滚 INSERT 备份 SQL。
"""
import os
import pymysql

DB = dict(host='115.159.194.149', port=3306, user='sadmin',
          password='Chinaunicom@1358', database='netsight', charset='utf8mb4',
          connect_timeout=10, autocommit=False)

BACKUP_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'backup')
BACKUP_FILE = os.path.join(BACKUP_DIR, 'workorder_assignee_fields_20261204.sql')

COLUMNS = [
    'id', 'tenant_id', 'order_no', 'source_type', 'event_id', 'device_code',
    'device_name', 'device_ip', 'device_type', 'device_location', 'fault_type',
    'severity', 'description', 'status', 'repairer_id', 'repairer_name',
    'dispatch_time', 'repair_start_time', 'repair_end_time', 'repair_result',
    'repair_photos', 'remark', 'create_time', 'update_time', 'del_flag',
]

# 命中口径：已指派(status=1)、有维修人、姓名为空（与代码修复前的脏数据一致）
WHERE = ("o.status = 1 AND o.repairer_id IS NOT NULL "
         "AND (o.repairer_name IS NULL OR o.repairer_name = '') AND o.del_flag = 0")


def sql_literal(v):
    if v is None:
        return 'NULL'
    if isinstance(v, (int, float)):
        return str(v)
    return "'" + str(v).replace("\\", "\\\\").replace("'", "\\'") + "'"


def main():
    os.makedirs(BACKUP_DIR, exist_ok=True)
    conn = pymysql.connect(**DB)
    try:
        cur = conn.cursor(pymysql.cursors.DictCursor)

        # 1. 读取命中工单全字段并生成备份 SQL
        cur.execute(f"SELECT {', '.join('o.' + c for c in COLUMNS)} "
                    f"FROM work_order o WHERE {WHERE} ORDER BY o.id")
        rows = cur.fetchall()
        print(f"命中待回填工单 {len(rows)} 条")
        if not rows:
            print("无待回填数据，退出。")
            return

        with open(BACKUP_FILE, 'w', encoding='utf-8') as f:
            f.write("-- 回填前备份：work_order 维修人姓名/指派时间\n")
            f.write("-- 生成时间：2026-12-04；库：netsight@115.159.194.149\n\n")
            for r in rows:
                vals = ', '.join(sql_literal(r[c]) for c in COLUMNS)
                cols = ', '.join('`' + c + '`' for c in COLUMNS)
                f.write(f"INSERT INTO work_order ({cols}) VALUES ({vals});\n")
        print(f"备份已写入：{BACKUP_FILE}")

        # 2. 事务内回填
        cur.execute(
            "UPDATE work_order o JOIN repairer r ON o.repairer_id = r.id "
            "SET o.repairer_name = r.name, "
            "o.dispatch_time = COALESCE(o.dispatch_time, o.create_time), "
            "o.update_time = NOW() "
            f"WHERE {WHERE}")
        affected = cur.rowcount
        conn.commit()
        print(f"已回填 {affected} 条工单")

        # 3. 回读核验
        cur.execute(
            "SELECT o.id, o.order_no, o.tenant_id, o.repairer_id, o.repairer_name, "
            "o.dispatch_time, o.create_time, o.status "
            "FROM work_order o WHERE o.id IN (" +
            ', '.join(str(r['id']) for r in rows) + ") ORDER BY o.id")
        print("\n回填后核验：")
        bad = 0
        for r in cur.fetchall():
            ok = bool(r['repairer_name']) and r['dispatch_time'] is not None and r['status'] == 1
            if not ok:
                bad += 1
            print(f"  id={r['id']} {r['order_no']} tenant={r['tenant_id']} "
                  f"repairer={r['repairer_id']}/{r['repairer_name']} "
                  f"dispatch={r['dispatch_time']} create={r['create_time']} "
                  f"status={r['status']} {'OK' if ok else 'CHECK'}")
        print(f"\n核验未通过：{bad} 条")
    finally:
        conn.close()


if __name__ == '__main__':
    main()
