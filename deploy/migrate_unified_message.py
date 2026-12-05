#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
NetSight 统一消息模型 —— 模板清洗与迁移脚本（v1.4.0）

作用：
  1. 备份 notification_template / notification_log / message_scene / message_variable；
  2. 按“同租户、同类型、启用、通道未被多场景共用、变量可解析”四条规则校验每一条模板；
  3. 能自动推导的模板升级为 spec_version=2 并写入 render_spec_json；
  4. 不可用模板置 enabled=0、needs_config=1（不删除任何数据）；
  5. 输出《迁移报告》与《待运营配置清单》。

依赖：
  pip install paramiko
  需先执行 netsight-server/sql/netsight-upgrade-v1.4.0-unified-message-model.sql

用法：
  # 预演（默认，只读，不改库）
  python deploy/migrate_unified_message.py --ssh-password *** --db-password ***

  # 实际执行
  python deploy/migrate_unified_message.py --ssh-password *** --db-password *** --apply

凭据也可走环境变量：NAMS_SSH_PASSWORD / NAMS_DB_PASSWORD。
"""

import argparse
import json
import os
import re
import sys
import time

try:
    import paramiko
except ImportError:
    sys.exit("缺少 paramiko，请先执行：pip install paramiko")

PLACEHOLDER = re.compile(r"\{\{\s*([A-Za-z0-9_]+)\s*\}\}")
NUMERIC_ONLY = re.compile(r"^\d{1,6}$")
TEST_WORDS = ("测试", "test", "validate", "demo", "样例")

# 通道被多场景共用时，保留语义最匹配的场景（其余停用，等待独立通道实例）
# 仅对阿里云短信生效：供应商模板号跟通道实例走；微信/PushPlus 的模板号在模板行内，允许共用实例。
CHANNEL_OWNER = {
    "tpl_device_offline": 10,
    "tpl_inspection_dispatch": 20,
    "tpl_order_dispatch": 30,
    "tpl_stock_low": 40,
    "tpl_manual": 50,
}

# 历史别名：归并到标准场景后停用，不重命名、不删除
SCENE_ALIASES = {
    "tpl_device_offline_aliyun": "tpl_device_offline",
    "tpl_device_offline2": "tpl_device_offline",
}

# 变量历史别名：存量模板里大量使用 device_location，渲染层需按 location 取值
VAR_ALIASES = {
    "device_location": "location",
}


def camel_to_snake(name: str) -> str:
    s = re.sub(r"(.)([A-Z][a-z]+)", r"\1_\2", name)
    return re.sub(r"([a-z0-9])([A-Z])", r"\1_\2", s).lower()


def normalize_code(code: str) -> str:
    code = (code or "").strip()
    return code.lower() if code.lower().startswith("tpl_") else code


def is_test_row(code: str, name: str) -> bool:
    blob = f"{code} {name or ''}".lower()
    return any(w in blob for w in TEST_WORDS)


class Server(object):
    def __init__(self, host, port, user, password):
        self.client = paramiko.SSHClient()
        self.client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
        self.client.connect(host, port, user, password, timeout=30)
        self.sftp = self.client.open_sftp()

    def run(self, command, timeout=300):
        _, out, err = self.client.exec_command(command, timeout=timeout)
        stdout = out.read().decode("utf-8", "replace")
        stderr = err.read().decode("utf-8", "replace")
        code = out.channel.recv_exit_status()
        return code, stdout, stderr

    def mysql(self, sql, db, user, password, timeout=300):
        path = "/tmp/_unified_msg_%d.sql" % int(time.time() * 1000)
        with self.sftp.open(path, "w") as fh:
            fh.write(sql)
        # -r（--raw）：禁止 mysql 二次转义，保证 JSON_ARRAYAGG 结果可被 json.loads 解析
        cmd = "mysql -u%s -p'%s' -N -B -r %s < %s" % (user, password, db, path)
        code, stdout, stderr = self.run(cmd, timeout=timeout)
        self.sftp.remove(path)
        if code != 0:
            raise RuntimeError("SQL 执行失败：%s" % stderr.strip())
        return stdout

    def close(self):
        try:
            self.sftp.close()
        finally:
            self.client.close()


def fetch_json(server, sql, db, user, password):
    text = server.mysql(sql, db, user, password).strip()
    if not text or text == "NULL":
        return []
    return json.loads(text)


def load_state(server, db, user, password):
    scenes = fetch_json(
        server,
        "SELECT JSON_ARRAYAGG(JSON_OBJECT('scene_code',scene_code,'scene_name',scene_name,"
        "'var_group',var_group,'title_template',title_template)) FROM message_scene;",
        db, user, password)
    variables = fetch_json(
        server,
        "SELECT JSON_ARRAYAGG(JSON_OBJECT('scene_code',scene_code,'var_name',var_name,"
        "'required',required)) FROM message_variable;",
        db, user, password)
    templates = fetch_json(
        server,
        "SELECT JSON_ARRAYAGG(JSON_OBJECT('id',id,'tenant_id',tenant_id,'code',template_code,"
        "'name',template_name,'ctype',channel_type,'cid',channel_id,'content',content,"
        "'enabled',enabled,'spec_version',spec_version,'needs_config',needs_config,"
        "'spec',render_spec_json)) FROM notification_template;",
        db, user, password)
    channels = fetch_json(
        server,
        "SELECT JSON_ARRAYAGG(JSON_OBJECT('id',id,'tenant_id',tenant_id,'ctype',channel_type,"
        "'name',channel_name,'enabled',enabled,'config',config_json)) FROM notify_channel;",
        db, user, password)
    return scenes or [], variables or [], templates or [], channels or []


def build_dictionary(scenes, variables):
    scene_map = {s["scene_code"]: s for s in scenes}
    group_of = {s["scene_code"]: s.get("var_group") for s in scenes}
    by_scope = {}
    for v in variables:
        by_scope.setdefault(v["scene_code"], set()).add(v["var_name"])

    def allowed(scene):
        names = set(by_scope.get("*", set()))
        names |= by_scope.get(group_of.get(scene) or "", set())
        names |= by_scope.get(scene, set())
        # 历史变量别名（如 device_location）只要对应规范变量存在即可继续使用
        names |= {alias for alias, canonical in VAR_ALIASES.items() if canonical in names}
        return names, names | {camel(x) for x in names}

    return scene_map, group_of, allowed


def camel(name):
    parts = name.split("_")
    return parts[0] + "".join(p.capitalize() for p in parts[1:])


def analyze(templates, channels, scenes, variables):
    scene_map, group_of, allowed = build_dictionary(scenes, variables)
    channel_map = {c["id"]: c for c in channels}

    # 通道被多少“非测试”的短信场景占用（仅阿里云短信需要独占实例）
    usage = {}
    for t in templates:
        if t["cid"] and t["ctype"] == "aliyun_sms" and not is_test_row(t["code"], t["name"]):
            usage.setdefault(t["cid"], set()).add(
                SCENE_ALIASES.get(normalize_code(t["code"]), normalize_code(t["code"])))

    results = []
    for t in templates:
        raw_code = normalize_code(t["code"])
        code = SCENE_ALIASES.get(raw_code, raw_code)
        item = {
            "id": t["id"], "tenant_id": t["tenant_id"], "code": code,
            "name": t["name"], "ctype": t["ctype"], "cid": t["cid"],
            "act": "keep", "notes": [], "spec": None, "title": None,
        }
        if raw_code != code:
            item["notes"].append("历史别名 %s，归并到 %s 后停用" % (raw_code, code))
            item["act"] = "disable"
        # 平台基线行（tenant_id=0）不参与存量清洗：不校验实例绑定、不升级、不停用
        if t["tenant_id"] == 0:
            item["act"] = "baseline"
            item["notes"].append("平台基线行，仅作覆盖回落兜底，不参与存量清洗")
            results.append(item)
            continue
        ch = channel_map.get(t["cid"]) if t["cid"] else None

        if code not in scene_map:
            item["act"] = "disable"
            item["notes"].append("场景未注册：%s" % code)
        if is_test_row(code, t["name"]):
            item["act"] = "disable"
            item["notes"].append("测试模板")
        if not t["cid"]:
            item["act"] = "disable"
            item["notes"].append("未绑定通道实例")
        elif ch is None:
            item["act"] = "disable"
            item["notes"].append("通道实例不存在：%s" % t["cid"])
        elif ch["tenant_id"] != t["tenant_id"]:
            item["act"] = "disable"
            item["notes"].append("通道实例属于租户 %s，跨租户绑定" % ch["tenant_id"])
        elif ch["ctype"] != t["ctype"]:
            item["act"] = "disable"
            item["notes"].append("通道类型不一致：%s vs %s" % (ch["ctype"], t["ctype"]))
        elif not ch["enabled"]:
            item["act"] = "disable"
            item["notes"].append("通道实例已停用")

        # 阿里云短信：一个实例只能对应一个供应商模板，被多场景共用时只保留语义最匹配的场景
        if t["cid"] and t["ctype"] == "aliyun_sms" and len(usage.get(t["cid"], ())) > 1:
            owner = min(usage[t["cid"]], key=lambda c: (CHANNEL_OWNER.get(c, 99), c))
            if code != owner:
                item["act"] = "disable"
                item["notes"].append("通道被多场景共用，保留 %s，需独立通道实例" % owner)

        cfg = {}
        if ch and ch.get("config"):
            try:
                cfg = json.loads(ch["config"])
            except ValueError:
                cfg = {}
                item["notes"].append("通道配置无法解析")

        # 已经是统一模型的模板：保持原样，保证脚本可重复执行
        existing = None
        if t.get("spec_version") == 2 and t.get("spec"):
            try:
                existing = json.loads(t["spec"]) if isinstance(t["spec"], str) else t["spec"]
            except ValueError:
                existing = None
        if item["act"] != "disable" and isinstance(existing, dict) and existing:
            item["spec"] = existing
            item["act"] = "keep"
            item["notes"].append("已是统一模型，保持不变")
        elif item["act"] != "disable":
            if t["ctype"] == "pushplus":
                content = (t["content"] or "").strip()
                if not content or NUMERIC_ONLY.match(content) or "测试内容" in content or len(content) < 8:
                    item["act"] = "disable"
                    item["notes"].append("正文为占位/无效内容：%s" % content[:20])
                else:
                    names, aliases = allowed(code)
                    unknown = [p for p in PLACEHOLDER.findall(content) if p not in aliases]
                    if unknown:
                        item["act"] = "disable"
                        item["notes"].append("正文含未知变量：%s" % ",".join(sorted(set(unknown))))
                    else:
                        item["spec"] = {"titleTemplate": "{{scene_title}}", "format": "html"}
                        item["title"] = (scene_map.get(code) or {}).get("title_template")
                        item["act"] = "upgrade"
                        item["notes"].append("正文有效，标题改为场景标题")

            elif t["ctype"] == "wechat":
                try:
                    desc = json.loads(t["content"] or "{}")
                except ValueError:
                    desc = None
                if not isinstance(desc, dict):
                    item["act"] = "disable"
                    item["notes"].append("微信描述符不是合法 JSON")
                else:
                    tpl_id = (desc.get("templateId") or "").strip()
                    if not tpl_id or "<" in tpl_id or "回填" in tpl_id:
                        item["act"] = "disable"
                        item["notes"].append("微信模板 ID 未申请（占位符）")
                    else:
                        names, aliases = allowed(code)
                        unknown = []
                        for f in desc.get("fields") or []:
                            unknown += [p for p in PLACEHOLDER.findall(str(f.get("value", "")))
                                        if p not in aliases]
                        if unknown:
                            item["act"] = "disable"
                            item["notes"].append("微信字段含未知变量：%s" % ",".join(sorted(set(unknown))))
                        else:
                            item["spec"] = {
                                "templateId": tpl_id,
                                "urlTemplate": desc.get("url") or "",
                                "fields": desc.get("fields") or [],
                            }
                            item["act"] = "upgrade"
                            item["notes"].append("由 content 描述符迁移")

            elif t["ctype"] == "aliyun_sms":
                provider_code = (cfg.get("templateCode") or "").strip()
                provider_vars = [x.strip() for x in (cfg.get("templateVarNames") or "").split(",") if x.strip()]
                if not provider_code:
                    item["act"] = "disable"
                    item["notes"].append("通道实例未配置阿里云模板号")
                elif not provider_vars:
                    item["act"] = "disable"
                    item["notes"].append("通道实例未配置模板变量映射")
                else:
                    names, aliases = allowed(code)
                    param_map, unknown = {}, []
                    for pv in provider_vars:
                        canonical = pv if pv in names else camel_to_snake(pv)
                        canonical = VAR_ALIASES.get(canonical, canonical)
                        if canonical in names:
                            param_map[pv] = canonical
                        else:
                            unknown.append(pv)
                    if unknown:
                        item["act"] = "disable"
                        item["notes"].append("供应商变量无法映射：%s" % ",".join(unknown))
                    else:
                        item["spec"] = {
                            "providerTemplateCode": provider_code,
                            "signName": cfg.get("signName") or "",
                            "paramMap": param_map,
                        }
                        item["act"] = "upgrade"
                        item["notes"].append("模板号 %s" % provider_code)
                        placeholders = set(PLACEHOLDER.findall(t["content"] or ""))
                        not_in_dict = placeholders - aliases
                        if not_in_dict:
                            item["notes"].append("正文占位符不在字典（短信正文不参与下发）：%s"
                                                 % ",".join(sorted(not_in_dict)))
        results.append(item)
    return results


def render_report(results, scenes, applied):
    ordered = sorted(results, key=lambda r: (r["tenant_id"], r["code"], r["ctype"], r["id"]))
    lines = []
    lines.append("# 统一消息模板迁移报告")
    lines.append("")
    lines.append("- 生成时间：%s" % time.strftime("%Y-%m-%d %H:%M:%S"))
    lines.append("- 模式：%s" % ("已写库（--apply）" if applied else "预演（未改库）"))
    lines.append("- 模板总数：%d" % len(results))
    for act, label in (("upgrade", "升级为统一模型"), ("keep", "保持不变"),
                       ("baseline", "平台基线行"), ("disable", "停用待配置")):
        lines.append("- %s：%d" % (label, sum(1 for r in results if r["act"] == act)))
    lines.append("")
    lines.append("## 一、升级明细")
    lines.append("")
    lines.append("| 模板ID | 租户 | 场景 | 通道 | 通道实例 | 说明 |")
    lines.append("|---|---|---|---|---|---|")
    for r in ordered:
        if r["act"] == "upgrade":
            lines.append("| %s | %s | %s | %s | %s | %s |" % (
                r["id"], r["tenant_id"], r["code"], r["ctype"], r["cid"], "；".join(r["notes"])))
    lines.append("")
    lines.append("## 二、平台基线行（tenant_id=0，仅作覆盖回落兜底）")
    lines.append("")
    lines.append("| 模板ID | 场景 | 通道 | 说明 |")
    lines.append("|---|---|---|---|")
    for r in ordered:
        if r["act"] == "baseline":
            lines.append("| %s | %s | %s | %s |" % (
                r["id"], r["code"], r["ctype"], "；".join(r["notes"])))
    lines.append("")
    lines.append("## 三、停用清单（needs_config=1, enabled=0）")
    lines.append("")
    lines.append("| 模板ID | 租户 | 场景 | 通道 | 通道实例 | 原因 |")
    lines.append("|---|---|---|---|---|---|")
    for r in ordered:
        if r["act"] == "disable":
            lines.append("| %s | %s | %s | %s | %s | %s |" % (
                r["id"], r["tenant_id"], r["code"], r["ctype"], r["cid"], "；".join(r["notes"])))
    lines.append("")
    lines.append("## 四、待运营配置清单")
    lines.append("")
    lines.append("| 租户 | 场景 | 通道 | 需要做的事 |")
    lines.append("|---|---|---|---|")
    seen = set()
    for r in ordered:
        if r["act"] != "disable":
            continue
        reason = "；".join(r["notes"])
        if "占位" in reason or "未申请" in reason:
            todo = "申请微信服务号模板并回填 templateId"
        elif "模板号" in reason or "变量无法映射" in reason:
            todo = "在阿里云控制台申请与场景匹配的模板，回填 providerTemplateCode/paramMap"
        elif "无效内容" in reason:
            todo = "重写正文后启用"
        elif "共用" in reason:
            todo = "为该场景创建独立通道实例"
        elif "跨租户" in reason:
            todo = "改绑本租户的通道实例"
        elif "未绑定" in reason:
            todo = "为该场景绑定/启用通道实例"
        elif "测试" in reason:
            todo = "确认后可删除"
        else:
            todo = "人工复核"
        key = (r["tenant_id"], r["code"], r["ctype"], todo)
        if key in seen:
            continue
        seen.add(key)
        lines.append("| %s | %s | %s | %s |" % (r["tenant_id"], r["code"], r["ctype"], todo))
    lines.append("")
    lines.append("## 五、场景字典")
    lines.append("")
    lines.append("| 场景 | 名称 | 变量组 | 默认标题 |")
    lines.append("|---|---|---|---|")
    for s in sorted(scenes, key=lambda x: x["scene_code"]):
        lines.append("| %s | %s | %s | %s |" % (
            s["scene_code"], s["scene_name"], s["var_group"], s.get("title_template") or ""))
    return "\n".join(lines) + "\n"


def to_sql_value(value):
    if value is None:
        return "NULL"
    return "'" + str(value).replace("\\", "\\\\").replace("'", "''") + "'"


def apply_changes(server, results, db, user, password):
    statements = []
    for r in results:
        if r["act"] == "upgrade":
            spec = json.dumps(r["spec"], ensure_ascii=False)
            statements.append(
                # 不动 enabled：管理员手工停用的模板不因迁移被重新打开
                "UPDATE notification_template SET spec_version=2, needs_config=0, "
                "title_template=%s, render_spec_json=%s WHERE id=%s;" % (
                    to_sql_value(r["title"]), to_sql_value(spec), r["id"]))
        elif r["act"] == "disable":
            statements.append(
                "UPDATE notification_template SET needs_config=1, enabled=0 WHERE id=%s;" % r["id"])
    if not statements:
        return 0
    server.mysql("START TRANSACTION;\n" + "\n".join(statements) + "\nCOMMIT;", db, user, password)
    return len(statements)


def main():
    parser = argparse.ArgumentParser(description="NetSight 统一消息模板迁移（默认 dry-run）")
    parser.add_argument("--host", default="115.159.194.149")
    parser.add_argument("--ssh-port", type=int, default=22)
    parser.add_argument("--ssh-user", default="root")
    parser.add_argument("--ssh-password", default=os.environ.get("NAMS_SSH_PASSWORD", ""))
    parser.add_argument("--db", default="netsight")
    parser.add_argument("--db-user", default="sadmin")
    parser.add_argument("--db-password", default=os.environ.get("NAMS_DB_PASSWORD", ""))
    parser.add_argument("--apply", action="store_true", help="实际写库（默认只预演）")
    parser.add_argument("--report", default="deploy/_unified_message_migration_report.md")
    args = parser.parse_args()

    if not args.ssh_password or not args.db_password:
        sys.exit("请提供 --ssh-password / --db-password 或设置 NAMS_SSH_PASSWORD / NAMS_DB_PASSWORD")

    server = Server(args.host, args.ssh_port, args.ssh_user, args.ssh_password)
    try:
        scenes, variables, templates, channels = load_state(server, args.db, args.db_user, args.db_password)
        if not scenes or not variables:
            sys.exit("message_scene / message_variable 为空，请先执行 v1.4.0 升级 SQL")

        stamp = time.strftime("%Y%m%d-%H%M%S")
        backup = "/opt/nams-server/backups/unified-message-%s.sql" % stamp
        code, _, err = server.run(
            "mkdir -p /opt/nams-server/backups && mysqldump -u%s -p'%s' --single-transaction %s "
            "notification_template notification_log message_scene message_variable > %s" % (
                args.db_user, args.db_password, args.db, backup))
        if code != 0:
            sys.exit("备份失败：%s" % err.strip())
        print("已备份：%s" % backup)

        results = analyze(templates, channels, scenes, variables)
        report = render_report(results, scenes, args.apply)
        local = os.path.abspath(args.report)
        os.makedirs(os.path.dirname(local), exist_ok=True)
        with open(local, "w", encoding="utf-8") as fh:
            fh.write(report)
        print("报告：%s" % local)

        counts = {k: sum(1 for r in results if r["act"] == k)
                  for k in ("upgrade", "keep", "baseline", "disable")}
        print("统计：升级 %(upgrade)s / 保持 %(keep)s / 基线 %(baseline)s / 停用 %(disable)s" % counts)

        if args.apply:
            n = apply_changes(server, results, args.db, args.db_user, args.db_password)
            print("已写库，影响 %d 行" % n)
        else:
            print("预演完成，未修改数据库；确认后追加 --apply 执行")
    finally:
        server.close()


if __name__ == "__main__":
    main()
