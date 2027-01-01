"""History for measure.sh: fills a copy of the app's database, and checks nothing goes missing from it.

  history.py fill DB          60 days of made-up connections (test data, no real person's)
  history.py age DB           adds connections older than the app keeps
  history.py totals DB        totals per day, connections still stored plus the permanent rows
  history.py kept A B [moved] fails unless every day in A has at least the same totals in B
  history.py more DB ROWS     that many more connections over the last 60 days
  history.py choices DB       blocks, a data limit and a quarantined app, as a person would have set
  history.py same OLD NEW     compares two apps' databases after the switch: every day, companies, countries, blocks
"""
import datetime as dt
import json
import random
import sqlite3
import sys
import time

DAY = 86_400_000
APPS = ["com.google.android.youtube", "com.android.chrome", "com.google.android.apps.maps", "com.google.android.gms", "com.google.android.gm",
        "com.android.vending", "com.google.android.apps.photos", "com.google.android.calendar", "com.google.android.apps.messaging", "com.urujlabs.trackermap.testtraffic"]
HOSTS = [("graph.facebook.com", "Meta (Facebook)", "IE", 1), ("app-measurement.com", "Google", "US", 1), ("www.googleapis.com", "Google", "IN", 0),
         ("i.ytimg.com", "Google", "IN", 0), ("sdk.appsflyer.com", "AppsFlyer", "DE", 1), ("d1.cloudfront.example", "Amazon AWS", "SG", 0),
         ("api.example.org", "Example", "JP", 0), ("t.branch.example", "Branch", "US", 1)]


def add(db, r, at, screen, blocked=0):
    host, owner, cc, tracker = r.choice(HOSTS)
    db.execute(
        "INSERT INTO flows(uid,pkg,start,end_,host,ip,port,proto,cc,asn,owner,company,category,tracker,up,down,screen,net,blocked,random,stalker,reason) "
        "VALUES(10100,?,?,?,?,'198.51.100.7',443,6,?,0,?,NULL,NULL,?,?,?,?,?,?,0,0,NULL)",
        (r.choice(APPS), at, at + 2000, host, cc, owner, tracker, r.randrange(20_000), r.randrange(900_000), screen, r.randrange(2), blocked))


def everything(path):
    db = sqlite3.connect(path)
    counted = "NOT (host IS NULL AND up = 0 AND blocked = 0)"
    days = {}
    mobile = "SUM(CASE WHEN net IN (1,4,5) THEN up+down ELSE 0 END)"
    for d, *t in db.execute(f"SELECT date(start/1000,'unixepoch'), COUNT(*), SUM(tracker), SUM(blocked), SUM(up+down), {mobile} FROM flows WHERE {counted} GROUP BY 1"):
        days[d] = t
    kept = 0
    for d, *t in db.execute("SELECT day, connections, trackers, blocked, bytes, mobile FROM daily"):
        days[d] = [a + b for a, b in zip(days.get(d, [0] * 5), t)]
        kept += t[0]
    one = lambda q: {x[0] for x in db.execute(q)}
    return {
        "days": days, "kept": kept, "rows": db.execute("SELECT COUNT(*) FROM flows").fetchone()[0],
        "companies": one(f"SELECT DISTINCT owner FROM flows WHERE {counted} AND blocked=0 AND IFNULL(category,'')<>'local_network'") | one("SELECT value FROM seen WHERE kind='company'"),
        "countries": one(f"SELECT DISTINCT cc FROM flows WHERE {counted} AND blocked=0 AND cc IS NOT NULL") | one("SELECT value FROM seen WHERE kind='country'"),
        "rules": sorted(db.execute("SELECT kind,value,when_,IFNULL(for_app,''),allow FROM rules")),
        "budgets": sorted(db.execute("SELECT pkg,limit_bytes FROM budgets")),
        "quarantine": one("SELECT pkg FROM quarantine") - {"com.urujlabs.trackermap"}, "self": one("SELECT pkg FROM quarantine") & {"com.urujlabs.trackermap"},
        "contacts": one("SELECT pkg||'|'||domain FROM contacts"),
    }


def same(old_path, new_path):
    old, new = everything(old_path), everything(new_path)
    today = max(old["days"])
    bad = []
    off = {d: (t, new["days"].get(d)) for d, t in old["days"].items() if d != today and new["days"].get(d) != t}
    extra = [d for d in new["days"] if d not in old["days"] and d < today]
    if off or extra: bad.append(f"days differ: {dict(list(off.items())[:4])} extra {extra[:4]}")
    # The old app went on for a moment after its files were made, so today may be a little short, never over what both saw.
    a, b = old["days"][today], new["days"].get(today, [0] * 5)
    if b[0] < a[0] - 300: bad.append(f"today is short: {a} became {b}")
    for k in ("companies", "countries"):
        # Ones the old app reached only in that last moment may be missing.
        lost = old[k] - new[k]
        if len(lost) > 3: bad.append(f"{k} lost: {sorted(map(str, lost))[:8]}")
    for k in ("rules", "budgets", "quarantine"):
        if old[k] != new[k]: bad.append(f"{k} differ: {old[k]} / {new[k]}")
    if new["self"]: bad.append("the new app is in its own quarantine")
    n = sum(t[0] for t in old["days"].values())
    print(f"== {'FAIL' if bad else 'same'}: {n} connections over {len(old['days'])} days in the old app; the new one has {sum(t[0] for t in new['days'].values())} over {len(new['days'])} "
          f"({new['rows']} single, {new['kept']} in permanent totals, old {old['rows']} and {old['kept']}), {len(new['companies'])} companies, {len(new['countries'])} countries, "
          f"{len(new['rules'])} blocks, {len(new['contacts'])} first contacts; today {a[0]} there, {b[0]} here")
    for x in bad: print("   ", x)
    return 1 if bad else 0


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
    elif what == "more":
        db = sqlite3.connect(path)
        for i in range(int(sys.argv[3])):
            add(db, r, now - 3_600_000 - r.randrange(60 * DAY), r.randrange(2), int(r.random() < 0.05))
        # Alike in everything, as when an app opens two at once and both are blocked. Both count.
        for _ in range(2):
            db.execute("INSERT INTO flows(uid,pkg,start,end_,host,ip,port,proto,cc,asn,owner,company,category,tracker,up,down,screen,net,blocked,random,stalker,reason) "
                       f"SELECT uid,pkg,start-{3 * DAY},end_-{3 * DAY},host,ip,port,proto,cc,asn,owner,company,category,tracker,0,0,screen,net,1,random,stalker,reason FROM flows LIMIT 7")
        db.commit(); db.execute("PRAGMA wal_checkpoint(TRUNCATE)"); db.close()
    elif what == "choices":
        db = sqlite3.connect(path)
        for kind, value, name, when, app in [("app", "com.android.chrome", "com.android.chrome", "ON_MOBILE", None), ("company", "facebook", "Meta (Facebook)", "ALWAYS", None),
                                             ("domain", "ads.example.com", "ads.example.com", "ALWAYS", "com.google.android.youtube")]:
            db.execute("INSERT INTO rules(kind,value,name,when_,for_app,allow) VALUES(?,?,?,?,?,0)", (kind, value, name, when, app))
        db.execute("INSERT INTO budgets(pkg,limit_bytes) VALUES('com.google.android.youtube', 200000000)")
        db.execute("INSERT INTO quarantine(pkg,since) VALUES('com.google.android.calendar', ?)", (now,))
        # An old app that quarantines new ones has done that to this one too: it must not come along.
        db.execute("INSERT INTO quarantine(pkg,since) VALUES('com.urujlabs.trackermap', ?)", (now,))
        db.commit(); db.execute("PRAGMA wal_checkpoint(TRUNCATE)"); db.close()
    elif what == "same":
        sys.exit(same(path, sys.argv[3]))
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
