#!/usr/bin/env python3
"""Creates (or logs into) three demo accounts on a running server and prints the README "Test logins" block.

Usage:  python scripts/seed-demo.py https://your-app.onrender.com
Safe to run again: existing accounts are reused.
"""
import json
import sys
import urllib.error
import urllib.request

BASE = (sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8080").rstrip("/")
PASSWORD = "Demo@12345"
ACCOUNTS = [
    ("CUSTOMER", "demo.customer@tomato.test", "Demo Customer", {}),
    ("RESTAURANT", "demo.restaurant@tomato.test", "Demo Restaurant", {"lat": 18.5204, "lng": 73.8567}),
    ("RIDER", "demo.rider@tomato.test", "Demo Rider", {"riderCapacity": 2}),
]


def post(path, body):
    req = urllib.request.Request(BASE + path, data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=90) as r:
            return r.status, json.loads(r.read().decode() or "null")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode() or "null")
        except ValueError:
            return e.code, None


print(f"Using {BASE} (the first call can take a minute if the server is asleep)\n")
rows = []
for role, email, name, extra in ACCOUNTS:
    code, js = post("/api/auth/register", {"email": email, "password": PASSWORD, "name": name, "role": role, **extra})
    if code == 409:
        code, js = post("/api/auth/login", {"email": email, "password": PASSWORD})
    if code in (200, 201) and js:
        rows.append((role, email, js["userId"]))
        print(f"OK    {role:<10} {email}")
    else:
        print(f"FAIL  {role:<10} {email} -> {code} {js}")

print("\n--- paste this under 'Test logins' in README.md ---\n")
print("| Role | Email | Password | User id |")
print("|---|---|---|---|")
for role, email, uid in rows:
    print(f"| {role} | {email} | {PASSWORD} | {uid} |")
print("| ADMIN | (your ADMIN_EMAIL) | (your ADMIN_PASSWORD) | created on first start |")
