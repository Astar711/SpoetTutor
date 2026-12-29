"""Find review candidates, never infer table ownership or a defect from a lexical match."""
from collections import defaultdict
from pathlib import Path
import re

BACKEND = Path(__file__).resolve().parents[2] / "backend"
TABLE = re.compile(r"\bcreate\s+table\s+(?:if\s+not\s+exists\s+)?\x60?(\w+)", re.I)
ACCESS = re.compile(
    r"\b(?P<op>delete\s+(?:\w+\s+)?from|insert(?:\s+ignore)?\s+into|update|from|join)"
    r"\s+\x60?(?P<table>\w+)\b", re.I
)


def scan():
    tables = set()
    for migration in BACKEND.glob("*/src/main/resources/db/migration/*.sql"):
        tables.update(t.lower() for t in TABLE.findall(migration.read_text(encoding="utf-8")))
    files = defaultdict(list)
    touches, writes = defaultdict(set), defaultdict(set)
    for path in sorted(BACKEND.glob("*/src/main/java/**/*.java")):
        module = path.relative_to(BACKEND).parts[0].removeprefix("sport-tutor-")
        files[module].append(path)
        # Join adjacent string literals. Dynamic identifiers, generated SQL and runtime paths need review.
        text = re.sub(r'"\s*\+\s*"', '', path.read_text(encoding="utf-8"))
        for match in ACCESS.finditer(text):
            table = match["table"].lower()
            if table not in tables:
                continue
            touches[table].add(module)
            if match["op"].lower() not in {"from", "join"}:
                writes[table].add((module, path.stem))
    return files, touches, writes


def main():
    files, touches, writes = scan()
    multi = {table for table, refs in writes.items() if len({m for m, _ in refs}) > 1}
    regular = {table for table in multi if len({module for module, name in writes[table]
                                                  if name != "LocalExamples"}) > 1}
    print(f"production Java files: {sum(map(len, files.values()))}, modules: {len(files)}")
    print(f"SQL table matches: {len(touches)}, multi-module: {sum(len(v)>1 for v in touches.values())}, "
          f"multi-module DML: {len(multi)}, excluding LocalExamples: {len(regular)}")
    for table in sorted(touches):
        writers = " ".join(f"{mod}/{cls}" for mod, cls in sorted(writes[table]))
        print(f"{'*' if table in multi else ' '} {table}: {','.join(sorted(touches[table]))} | {writers}")


if __name__ == "__main__":
    main()
