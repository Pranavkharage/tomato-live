#!/usr/bin/env python3
"""Prints a correctly signed payment.succeeded webhook for local/live testing.

Usage:
  python scripts/sign-webhook.py <order_id> <amount> [base_url] [secret]

Example:
  python scripts/sign-webhook.py 3f2c...-uuid 398.00 https://your-app.onrender.com
It prints the X-Signature header, the body, and a ready-to-run curl command.
"""
import hashlib
import hmac
import json
import sys
import time

if len(sys.argv) < 3:
    sys.exit(__doc__)

order_id, amount = sys.argv[1], sys.argv[2]
base_url = sys.argv[3] if len(sys.argv) > 3 else "http://localhost:8080"
secret = sys.argv[4] if len(sys.argv) > 4 else "whsec_aiopen_r2_test"

body = json.dumps(
    {"id": f"evt_{int(time.time() * 1000)}", "type": "payment.succeeded",
     "data": {"order_id": order_id, "amount": float(amount)}},
    separators=(",", ":"),
)
t = str(int(time.time()))
sig = hmac.new(secret.encode(), f"{t}.{body}".encode(), hashlib.sha256).hexdigest()
header = f"t={t},v1={sig}"

print("X-Signature:", header)
print("Body:", body)
print()
print(f"curl -X POST {base_url}/api/payments/webhook -H \"Content-Type: application/json\" "
      f"-H \"X-Signature: {header}\" -d '{body}'")
