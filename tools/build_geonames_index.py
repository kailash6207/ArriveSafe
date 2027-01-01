"""Build an ArriveSafe offline place index from official GeoNames ZIP files."""

import argparse
from pathlib import Path
import sqlite3
from zipfile import ZipFile


def import_places(database, archive):
    with ZipFile(archive) as source:
        with source.open(f"{archive.stem}.txt") as records:
            places = []
            names = []
            count = 0
            for raw in records:
                fields = raw.decode("utf-8").rstrip("\r\n").split("\t")
                if len(fields) != 19:
                    raise ValueError(f"{archive.name}: invalid record at line {count + 1}")
                place_id = int(fields[0])
                name, ascii_name = fields[1:3]
                latitude, longitude = map(float, fields[4:6])
                if not name or not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
                    raise ValueError(f"{archive.name}: invalid name or coordinates for {place_id}")
                places.append((place_id, name, latitude, longitude, fields[6], fields[7],
                               fields[8], fields[10], int(fields[14] or 0)))
                names.extend((key, place_id) for key in {name.lower(), ascii_name.lower()} if key)
                count += 1
                if len(places) == 10_000:
                    write_batch(database, places, names)
            write_batch(database, places, names)
    return count


def write_batch(database, places, names):
    database.executemany("INSERT OR IGNORE INTO places VALUES (?,?,?,?,?,?,?,?,?)", places)
    database.executemany("INSERT INTO names VALUES (?,?)", names)
    places.clear()
    names.clear()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-o", "--output", type=Path, required=True)
    parser.add_argument("archives", type=Path, nargs="+")
    args = parser.parse_args()
    if args.output.exists():
        parser.error(f"Output already exists: {args.output}")
    temporary = args.output.with_name(f"{args.output.name}.building")
    if temporary.exists():
        parser.error(f"Temporary output already exists: {temporary}")

    database = sqlite3.connect(temporary)
    try:
        database.executescript("""
            PRAGMA user_version = 1;
            CREATE TABLE places (
                id INTEGER PRIMARY KEY, name TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL,
                feature_class TEXT NOT NULL, feature_code TEXT NOT NULL, country TEXT NOT NULL,
                admin1 TEXT NOT NULL, population INTEGER NOT NULL
            );
            CREATE TABLE names (key TEXT NOT NULL, id INTEGER NOT NULL);
        """)
        with database:
            for archive in args.archives:
                count = import_places(database, archive)
                print(f"{archive.name}: read {count:,} records", flush=True)
            database.execute("CREATE INDEX names_by_key ON names(key, id)")
        if database.execute("PRAGMA quick_check").fetchone() != ("ok",):
            raise ValueError("SQLite integrity check failed")
        places = database.execute("SELECT count(*) FROM places").fetchone()[0]
        print(f"{places:,} unique places", flush=True)
    except BaseException:
        database.close()
        temporary.unlink(missing_ok=True)
        raise
    else:
        database.close()
        temporary.rename(args.output)


if __name__ == "__main__":
    main()
