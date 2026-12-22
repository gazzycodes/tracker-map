"""History for measure.sh: fills a copy of the app's database, and checks nothing goes missing from it.

  history.py fill DB          60 days of made-up connections (test data, no real person's)
  history.py age DB           adds connections older than the app keeps
  history.py totals DB        totals per day, connections still stored plus the permanent rows
  history.py kept A B [moved] fails unless every day in A has at least the same totals in B
"""
import datetime as dt
import json
import random
import sqlite3
import sys
import time

DAY = 86_400_000
APPS = ["com.google.android.youtube", "com.android.chrome", "com.google.android.apps.maps", "com.google.android.gms", "com.google.android.gm",
        "com.android.vending", "com.google.android.apps.photos", "com.google.android.calendar", "com.google.android.apps.messaging", "com.uruj.trackermap.testtraffic"]
HOSTS = [("graph.facebook.com", "Meta (Facebook)", "IE", 1), ("app-measurement.com", "Google", "US", 1), ("www.googleapis.com", "Google", "IN", 0),
         ("i.ytimg.com", "Google", "IN", 0), ("sdk.appsflyer.com", "AppsFlyer", "DE", 1), ("d1.cloudfront.example", "Amazon AWS", "SG", 0),
         ("api.example.org", "Example", "JP", 0), ("t.branch.example", "Branch", "US", 1)]


def add(db, r, at, screen, blocked=0):
    host, owner, cc, tracker = r.choice(HOSTS)
    db.execute(
        "INSERT INTO flows(uid,pkg,start,end_,host,ip,port,proto,cc,asn,owner,company,category,tracker,up,down,screen,net,blocked,random,stalker,reason) "
        "VALUES(10100,?,?,?,?,'198.51.100.7',443,6,?,0,?,NULL,NULL,?,?,?,?,?,?,0,0,NULL)",
        (r.choice(APPS), at, at + 2000, host, cc, owner, tracker, r.randrange(20_000), r.randrange(900_000), screen, r.randrange(2), blocked))


def main():
    what, path = sys.argv[1], sys.argv[2]
    now = int(time.time() * 1000)
    r = random.Random(17)
    if what in ("fill", "age"):
        db = sqlite3.connect(path)
        if what == "fill":
            for d in range(60):
                for _ in range(150):
                    add(db, r, now - d * DAY - r.randrange(DAY), 1, int(r.random() < 0.05))
            # Last night, with the screen off, from more apps than fit on a screen.
            today = dt.datetime.now(dt.timezone.utc).replace(hour=0, minute=0, second=0, microsecond=0)
            if dt.datetime.now(dt.timezone.utc).hour < 5:
                today -= dt.timedelta(days=1)
            for _ in range(300):
                add(db, r, int(today.timestamp() * 1000) + r.randrange(3_700_000, 17_000_000), 0)
        else:
            for d in range(95, 125):
                for _ in range(40):
                    add(db, r, now - d * DAY - r.randrange(DAY), 1)
        db.commit()
        db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
        db.close()
    elif what == "totals":
        db = sqlite3.connect(path)
        days = {}
        q = ("SELECT date(start/1000,'unixepoch'), COUNT(*), SUM(tracker), SUM(blocked), SUM(up+down) FROM flows "
             "WHERE NOT (host IS NULL AND up = 0 AND blocked = 0) GROUP BY 1")
        for d, *t in db.execute(q):
            days[d] = t
        kept = 0
        if db.execute("SELECT COUNT(*) FROM sqlite_master WHERE name='daily'").fetchone()[0]:
            for d, *t in db.execute("SELECT day, connections, trackers, blocked, bytes FROM daily"):
                days[d] = [a + b for a, b in zip(days.get(d, [0] * 4), t)]
                kept += t[0]
        oldest = db.execute("SELECT MIN(start) FROM flows").fetchone()[0]
        print(json.dumps({"days": days, "kept": kept, "oldest_days": (now - oldest) / DAY, "version": db.execute("PRAGMA user_version").fetchone()[0]}))
    elif what == "kept":
        a, b = json.load(open(path)), json.load(open(sys.argv[3]))
        newest = max(a["days"])
        short = {d: (t, b["days"].get(d)) for d, t in a["days"].items()
                 if d not in b["days"] or (any(y < x for x, y in zip(t, b["days"][d])) if d == newest else b["days"][d] != t)}
        total = sum(t[0] for t in a["days"].values())
        ok = not short
        if len(sys.argv) > 4:
            ok = ok and b["kept"] > 0 and b["oldest_days"] <= 90.1
            print(f"== {'kept' if ok else 'FAIL'}: {total} connections over {len(a['days'])} days, {b['kept']} of them now in the permanent totals, oldest still stored {b['oldest_days']:.1f} days")
        else:
            print(f"== {'kept' if ok else 'FAIL'}: {total} connections over {len(a['days'])} days, database version {a['version']} to {b['version']}, every day's totals the same")
        if short:
            print("differs:", dict(list(short.items())[:5]))
        sys.exit(0 if ok else 1)


main()
