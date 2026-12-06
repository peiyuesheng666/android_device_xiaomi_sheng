#!/usr/bin/env python3
"""Replay the production SQL against disposable copies of the product DMS databases."""
import sqlite3
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import TemporaryDirectory

from export_programs import TABLES, generate

SQL = Path(__file__).with_name('programs.sql').read_text()


def snapshot(db):
    names = db.execute("SELECT name FROM sqlite_master WHERE type='table'")
    return {name: db.execute(f'SELECT * FROM {name} ORDER BY _id').fetchall()
            for name, in names}


def migrate(path, sql=SQL):
    db = sqlite3.connect(path)
    try:
        db.executescript(sql)
    finally:
        db.close()  # Same rollback boundary as the production launcher.


def regression(stock, seed, dst):
    with sqlite3.connect(seed.resolve().as_uri()+'?mode=ro', uri=True) as seed_db:
        assert generate(seed_db) == SQL
    dst.write_bytes(stock.read_bytes())
    with sqlite3.connect(dst) as db:
        assert db.execute("UPDATE profile_endpoints SET dialog_enhancer_amount='7' WHERE "
                          "custom_name='custom' AND profile_id='2' AND endpoint='headphone'").rowcount == 1
        assert db.execute("UPDATE geq_presets SET geq_gain=replace(geq_gain,'0','2') WHERE "
                          "custom_name='custom' AND profile_id='2'").rowcount == 1
        original = snapshot(db)
    source = dst.read_bytes()
    with ThreadPoolExecutor(2) as pool:
        list(pool.map(migrate, [dst, dst]))
    with sqlite3.connect(dst) as db:
        complete = snapshot(db)
        for table, rows in original.items():
            assert complete[table][:len(rows)] == rows, table
            assert len(complete[table])-len(rows) == (TABLES[table][1] if table in TABLES else 0)
        assert db.execute('PRAGMA integrity_check').fetchone() == ('ok',)
    migrate(dst)
    with sqlite3.connect(dst) as db:
        assert snapshot(db) == complete
    for mutation, sql in [
        ("UPDATE configuration SET value='unknown' WHERE key='signature'", SQL),
        ("UPDATE profiles SET profile_id='9' WHERE profile_id='0'", SQL),
        (None, SQL.replace('INSERT INTO device_tunings (_id,',
                           'INSERT INTO guard VALUES (0); INSERT INTO device_tunings (_id,')),
    ]:
        dst.write_bytes(source)
        with sqlite3.connect(dst) as db:
            if mutation:
                db.execute(mutation)
            before = snapshot(db)
        try:
            migrate(dst, sql)
        except sqlite3.IntegrityError:
            pass
        else:
            raise AssertionError('expected rejection')
        with sqlite3.connect(dst) as db:
            assert snapshot(db) == before


if __name__ == '__main__':
    stock, seed = map(Path, sys.argv[1:])
    with TemporaryDirectory() as tmp:
        regression(stock, seed, Path(tmp)/'working.db')
    print('PASS: OEM export, existing rows/IDs, concurrent and repeat imports, foreign signature, collision, late rollback')
