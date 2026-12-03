# -*- coding: utf-8 -*-
"""接口 smoke：登录维修人陈国锋，核验工单 373 详情返回 repairerName/dispatchTime。"""
import json
import urllib.request
import redis

BASE = "http://115.159.194.149/prod-api"
PHONE = "13362489328"
ORDER_ID = 373


def req(method, path, body=None, token=None):
    url = BASE + path
    data = json.dumps(body).encode() if body is not None else b""
    r = urllib.request.Request(url, data=data, method=method)
    r.add_header("Content-Type", "application/json")
    if token:
        r.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(r, timeout=15) as resp:
        return json.loads(resp.read().decode())


# 1. 发验证码 + Redis 读取
import urllib.parse
urllib.request.urlopen(urllib.request.Request(
    BASE + "/auth/sms-code?" + urllib.parse.urlencode({"phone": PHONE}), method="POST"), timeout=15)

r = redis.Redis(host="115.159.194.149", port=6379, db=0, socket_timeout=8)
code = r.get("netsight:sms:code:" + PHONE)
code = code.decode() if code else None
print("redis code:", code)
if not code:
    raise SystemExit("验证码读取失败")

# 2. 登录
login = req("POST", "/auth/login", {"phone": PHONE, "code": code, "clientType": "pc"})
print("login:", login.get("code"), login.get("msg"))
token = (login.get("data") or {}).get("token")
if not token:
    raise SystemExit("登录失败: " + json.dumps(login, ensure_ascii=False))

# 3. H5 工单详情
detail = req("GET", f"/m/order/{ORDER_ID}", token=token)
print("detail code:", detail.get("code"), detail.get("msg"))
order = (detail.get("data") or {}).get("order") or {}
for k in ("id", "orderNo", "status", "repairerId", "repairerName", "dispatchTime", "createTime"):
    print(f"  {k}: {order.get(k)}")

assert order.get("repairerName") == "陈国锋", "repairerName 未回填"
assert order.get("dispatchTime") is not None, "dispatchTime 未回填"
assert order.get("status") == 1, "状态应为已派单"
print("\n✅ 接口核验通过：repairerName 与 dispatchTime 均已返回")
