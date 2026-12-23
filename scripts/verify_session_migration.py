"""Smoke test actual Kotlin SQL on SQLite (not Android instrumentation)."""
from pathlib import Path
import re
import sqlite3

src = Path("app/src/main/java/com/sockc/motodash/SessionStore.kt").read_text()
def sql(prefix):
    return next(s for s in re.findall(r'db\.execSQL\("([^"]+)"\)', src) if s.startswith(prefix))
new = sql("CREATE TABLE sessions")
alter = sql("ALTER TABLE sessions")
points = sql("CREATE TABLE points")
old = new.replace(",discharge_ah REAL)", ")")
assert old != new
db = sqlite3.connect(":memory:")
db.execute(old)
db.execute(points)
row = ("id", "pack", "RIDE", 1, 2, 60., 1., 25., 2., .03, 90, 89, 8, 24, 40., 0)
db.execute("INSERT INTO sessions VALUES (" + ",".join("?"*16) + ")", row)
db.execute("INSERT INTO points VALUES ('id', 15, 8, 24)")
db.execute(alter)
assert db.execute("SELECT * FROM sessions").fetchone() == row + (None,)
assert db.execute("SELECT * FROM points").fetchone() == ("id", 15, 8, 24)
db.execute("UPDATE sessions SET discharge_ah=0.5")
assert db.execute("SELECT discharge_ah FROM sessions").fetchone() == (0.5,)
fresh = sqlite3.connect(":memory:")
fresh.execute(new)
assert db.execute("PRAGMA table_info(sessions)").fetchall() == fresh.execute("PRAGMA table_info(sessions)").fetchall()
backup = Path("app/src/main/java/com/sockc/motodash/LocalBackup.kt").read_text()
cols, types = re.search(r'val sessions=Table\("sessions","([^"]+)"\.split\(" "\),"([^"]+)"\)', backup).groups()
assert cols.split() == [r[1] for r in db.execute("PRAGMA table_info(sessions)")]
assert len(types) == 17 and types[-1] == "N"
print("PASS SQLite v1 -> v2 preservation, nullable legacy Ah, new schema and backup column alignment")
