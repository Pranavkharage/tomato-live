#!/usr/bin/env python3
"""Race simulator: many moving riders, many orders, then proves nobody got a double assignment
and nobody carries more than their capacity.

Usage:  python scripts/simulator.py <base_url> [riders=100] [orders=300] [seconds=120] [capacity=2]
Start small to check things work:   python scripts/simulator.py https://your-app.onrender.com 10 20 30
Needs only Python 3.
"""
import hashlib
import hmac
import json
import random
import statistics
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor

BASE = (sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8080").rstrip("/")
RIDERS = int(sys.argv[2]) if len(sys.argv) > 2 else 100
ORDERS = int(sys.argv[3]) if len(sys.argv) > 3 else 300
SECONDS = int(sys.argv[4]) if len(sys.argv) > 4 else 120
CAPACITY = int(sys.argv[5]) if len(sys.argv) > 5 else 2
SECRET = "whsec_aiopen_r2_test"
POLL_SECONDS = 1.5
PING_SECONDS = 5

lock = threading.Lock()
stop = threading.Event()
latencies = []
stats = Counter()
accepted_by = defaultdict(set)   # order_id -> riders whose accept returned 200
violations = []


def call(method, path, body=None, token=None, headers=None, raw=None, timeout=60):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    h = {"Content-Type": "application/json"}
    if token:
        h["Authorization"] = "Bearer " + token
    if headers:
        h.update(headers)
    req = urllib.request.Request(BASE + path, data=data, headers=h, method=method)
    start = time.time()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            code, text = r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        code, text = e.code, e.read().decode()
    except (urllib.error.URLError, TimeoutError, OSError):
        code, text = 0, ""
    with lock:
        latencies.append(time.time() - start)
        if code == 0 or code >= 500:
            stats["errors_5xx_or_network"] += 1
    try:
        js = json.loads(text) if text else None
    except ValueError:
        js = None
    return code, js


def wait_up():
    print("Waking the server...")
    for _ in range(40):
        code, js = call("GET", "/health", timeout=30)
        if code == 200:
            return True
        time.sleep(8)
    return False


def rider_loop(rider):
    held = []
    last_ping = 0.0
    me = rider["id"]
    while not stop.is_set():
        now = time.time()
        if now - last_ping >= PING_SECONDS:
            call("POST", f"/api/riders/{me}/location",
                 {"lat": rider["lat"] + random.uniform(-0.002, 0.002),
                  "lng": rider["lng"] + random.uniform(-0.002, 0.002)}, rider["token"])
            last_ping = now
        code, js = call("GET", f"/api/riders/{me}/offers", token=rider["token"])
        if code == 200 and isinstance(js, dict):
            for off in js.get("offers", []):
                c, _ = call("POST", f"/api/riders/{me}/offers/{off['offer_id']}/accept", token=rider["token"])
                if c == 200:
                    with lock:
                        accepted_by[off["order_id"]].add(me)
                        stats["accepted"] += 1
                    if off["order_id"] not in held:
                        held.append(off["order_id"])
                elif c == 409:
                    with lock:
                        stats["accept_refused_409"] += 1
                else:
                    with lock:
                        stats[f"accept_other_{c}"] += 1
        if len(held) > CAPACITY:
            with lock:
                violations.append(f"rider {me} holds {len(held)} orders (capacity {CAPACITY})")
        if held:  # deliver one order per loop so slots free up
            oid = held[0]
            c1, _ = call("POST", f"/api/orders/{oid}/status", {"status": "PICKED_UP"}, rider["token"])
            c2, _ = call("POST", f"/api/orders/{oid}/status", {"status": "DELIVERED"}, rider["token"]) if c1 == 200 else (0, None)
            if c1 == 200 and c2 == 200:
                held.pop(0)
                with lock:
                    stats["delivered"] += 1
        time.sleep(POLL_SECONDS)


def place_order(i, start, customers, restaurants, results):
    time.sleep(max(0.0, start + i * (SECONDS / ORDERS) - time.time()))
    cust = customers[i % len(customers)]
    rest = restaurants[i % len(restaurants)]
    body = {"restaurant_id": rest["id"], "items": [{"name": "Pizza", "quantity": 1, "unit_price": 100.0 + (i % 5)}],
            "delivery": {"lat": rest["lat"] + 0.01, "lng": rest["lng"] + 0.01}}
    code, o = call("POST", "/api/orders", body, cust["token"], {"Idempotency-Key": f"sim-{uuid.uuid4().hex}"})
    if code != 201:
        with lock:
            stats["order_create_failed"] += 1
        return
    oid = o["id"]
    payload = json.dumps({"id": "evt_" + uuid.uuid4().hex, "type": "payment.succeeded",
                          "data": {"order_id": oid, "amount": float(o["total"])}}, separators=(",", ":"))
    t = str(int(time.time()))
    sig = hmac.new(SECRET.encode(), f"{t}.{payload}".encode(), hashlib.sha256).hexdigest()
    c1, _ = call("POST", "/api/payments/webhook", raw=payload.encode(), headers={"X-Signature": f"t={t},v1={sig}"})
    c2, _ = call("POST", f"/api/orders/{oid}/status", {"status": "READY"}, rest["token"])
    if c1 == 200 and c2 == 200:
        with lock:
            results[oid] = cust["token"]
            stats["orders_ready"] += 1
    else:
        with lock:
            stats["order_pipeline_failed"] += 1


def main():
    if not wait_up():
        sys.exit("Server did not come up.")
    code, actors = call("POST", "/api/eval/actors", {"riders": RIDERS, "restaurants": 5, "customers": 20,
                                                     "near": {"lat": 18.52, "lng": 73.85}, "rider_capacity": CAPACITY})
    if code != 200:
        sys.exit(f"Could not create actors ({code}): is EVAL_ENABLED=true?")
    restaurants, customers = actors["restaurants"], actors["customers"]
    riders = []
    for r in actors["riders"]:
        home = random.choice(restaurants)
        riders.append({**r, "lat": home["lat"] + random.uniform(-0.02, 0.02),
                       "lng": home["lng"] + random.uniform(-0.02, 0.02)})

    print(f"{RIDERS} riders (capacity {CAPACITY}), {ORDERS} orders over {SECONDS}s against {BASE}")
    rider_threads = [threading.Thread(target=rider_loop, args=(r,), daemon=True) for r in riders]
    for th in rider_threads:
        th.start()
    time.sleep(6)  # let every rider send a first location ping

    results = {}
    start = time.time()
    with ThreadPoolExecutor(max_workers=30) as pool:
        for i in range(ORDERS):
            pool.submit(place_order, i, start, customers, restaurants, results)
    print(f"all orders placed ({stats['orders_ready']} READY); waiting for assignments and deliveries...")

    deadline = time.time() + 120
    while time.time() < deadline:
        done = stats["delivered"]
        if done >= stats["orders_ready"]:
            break
        time.sleep(3)
    stop.set()
    time.sleep(2)

    # ---- verify from the server's point of view
    assigned, riders_seen, unassigned = 0, defaultdict(int), 0
    for oid, token in list(results.items()):
        code, js = call("GET", f"/api/orders/{oid}", token=token)
        if code == 200 and js.get("riderId"):
            assigned += 1
            riders_seen[js["riderId"]] += 1
        else:
            unassigned += 1

    double = {o: r for o, r in accepted_by.items() if len(r) > 1}
    lat = sorted(latencies)
    print("\n================ RESULT ================")
    print(f"orders READY: {stats['orders_ready']}   assigned: {assigned}   still unassigned: {unassigned}")
    print(f"accepted: {stats['accepted']}   refused (409): {stats['accept_refused_409']}   delivered: {stats['delivered']}")
    print(f"requests: {len(lat)}   p50 {statistics.median(lat)*1000:.0f} ms   "
          f"p95 {lat[int(len(lat)*0.95)-1]*1000:.0f} ms   max {lat[-1]*1000:.0f} ms   "
          f"errors: {stats['errors_5xx_or_network']}")
    other = {k: v for k, v in stats.items() if k.startswith("accept_other") or k.startswith("order_")}
    if other:
        print("other counters:", dict(other))

    ok = True
    if double:
        ok = False
        print(f"FAIL  {len(double)} orders were accepted by MORE THAN ONE rider: {list(double.items())[:3]}")
    else:
        print("PASS  no order was accepted by two riders")
    if violations:
        ok = False
        print(f"FAIL  capacity violations: {violations[:3]}")
    else:
        print(f"PASS  no rider ever held more than {CAPACITY} orders")
    if stats["errors_5xx_or_network"]:
        print("NOTE  some requests failed (5xx or timeouts): the free instance may be overloaded")
    sys.exit(0 if ok else 1)


main()
