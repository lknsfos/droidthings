"""One line for each converted file: how many tensors it has and a hash over all of them."""
import hashlib, pathlib, sqlite3, sys
for file in sorted(pathlib.Path(sys.argv[1]).glob("*.swift.ckpt")):
    digest, count = hashlib.sha256(), 0
    for row in sqlite3.connect(file).execute("SELECT name, type, format, datatype, dim, data FROM tensors ORDER BY name"):
        digest.update(f"{row[0]} {row[1]} {row[2]} {row[3]} {len(row[5])} ".encode() + row[4] + row[5])
        count += 1
    print(file.name.removesuffix(".swift.ckpt"), count, digest.hexdigest())
