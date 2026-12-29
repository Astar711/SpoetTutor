"""Build the ADD reading view. Check declared edges and, after clean verify, actual bytecode."""
import argparse
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
BACKEND = ROOT / "backend"
MODEL = ROOT / ".arch"
VIEW = ROOT / "docs/architecture/ADD架构图谱.md"


def same(label, expected, actual):
    if expected != actual:
        raise ValueError(f"{label}: missing {sorted(expected - actual)}, extra {sorted(actual - expected)}")


def coordinates():
    """Only direct project dependencies of production modules. Do not count the parent or BOM."""
    root = ET.parse(BACKEND / "pom.xml")
    names, deps = {}, {}
    for module in root.findall("./{*}modules/{*}module"):
        path = BACKEND / module.text
        pom = ET.parse(path / "pom.xml")
        name = pom.findtext("./{*}artifactId").removeprefix("sport-tutor-")
        if name in names:
            raise ValueError(f"Duplicate module {name}")
        names[name] = path
        deps[name] = {
            dep.findtext("{*}artifactId").removeprefix("sport-tutor-")
            for dep in pom.findall("./{*}dependencies/{*}dependency")
            if dep.findtext("{*}groupId") == "com.sporttutor"
            and dep.findtext("{*}scope", "compile") in {"compile", "provided"}
        }
    return names, {(a, b) for a, targets in deps.items() for b in targets}


def edges(lines, pattern, label):
    result = set()
    for raw in lines:
        match = re.fullmatch(pattern, raw.strip())
        if not match or match.groups() in result:
            raise ValueError(f"{label}: invalid or duplicate edge: {raw}")
        result.add(match.groups())
    return result


def module_edges(body, names):
    labels, links = set(), []
    for line in body.splitlines()[1:]:
        node = re.fullmatch(r'([\w-]+)\["[^"]+"\]', line.strip())
        if node:
            labels.add(node[1])
        elif line.strip():
            links.append(line)
    same("module nodes", set(names), labels)
    return edges(links, r"([\w-]+) --> ([\w-]+)", "modules")


def java(tool, *args):
    home = os.environ.get("JAVA_HOME")
    command = Path(home) / "bin" / tool if home else tool
    return subprocess.check_output([command, *args], encoding="utf-8", errors="replace")


def compiled_edges(modules):
    owners, roots = {}, []
    for name, path in modules.items():
        root = path / "target/classes"
        classes = list(root.rglob("*.class"))
        if not classes:
            raise ValueError(f"Missing {root}. Run Maven clean verify first.")
        roots.append(root)
        for file in classes:
            cls = ".".join(file.relative_to(root).with_suffix("").parts)
            if cls in owners:
                raise ValueError(f"Duplicate class {cls}")
            owners[cls] = name
    output = java("jdeps", "-verbose:class", "-filter:none", *roots)
    return {(owners[a], owners[b]) for a, b in re.findall(r"^\s+(\S+) +-> +(\S+)", output, re.M)
            if a in owners and b in owners and owners[a] != owners[b]}


def check_order(body, modules):
    cp = os.pathsep.join(str(modules[m] / "target/classes") for m in ("trade", "common"))
    probe = Path(__file__).with_name("OrderTransitions.java")
    results = java("java", "--class-path", cp, probe).splitlines()
    allowed = {(a, b) for a, b, verdict in map(str.split, results) if verdict == "allow"}
    states = {row.split()[0] for row in results}
    if not states or len(results) != len(states) ** 2:
        raise ValueError("Missing order transition results")
    ends = states - {a for a, _ in allowed}
    expected = allowed | {("[*]", "PENDING")} | {(end, "[*]") for end in ends}
    transitions = edges(body.splitlines()[1:], r"([A-Z_]+|\[\*\]) --> ([A-Z_]+|\[\*\])(?: : .+)?", "order")
    same("order transitions", expected, transitions)
    return len(results), len(allowed), len(ends)


def diagrams():
    sources = {}
    for java_file in BACKEND.glob("*/src/*/java/**/*.java"):
        sources.setdefault(java_file.name, []).append(java_file)
    for path in sorted(MODEL.rglob("*.mmd")):
        text = path.read_text(encoding="utf-8")
        title, note, evidence, body = text.split("\n", 3)
        if not (title.startswith("%% title ") and note.startswith("%% note ")
                and evidence.startswith("%% evidence ") and body.startswith(("flowchart ", "sequenceDiagram", "stateDiagram-v2"))):
            raise ValueError(f"Invalid model header {path}")
        links = []
        for token in evidence.removeprefix("%% evidence ").split():
            matches = sources.get(token, [ROOT / token])
            if (len(matches) != 1 or not matches[0].is_file()
                    or not matches[0].resolve().is_relative_to(ROOT)
                    or ".." in Path(token).parts or Path(token).is_absolute()):
                raise ValueError(f"{path}: ambiguous or missing source {token}")
            links.append(matches[0].relative_to(ROOT))
        if not links or not title[9:].strip() or not note[8:].strip():
            raise ValueError(f"No evidence for {path}")
        yield path.relative_to(MODEL).as_posix(), (title.removeprefix("%% title "), note.removeprefix("%% note "), body.strip(), links)


def reading_view(models):
    lines = ["# SportTutor ADD 架构图谱", "",
             "<!-- 由 deploy/architecture/model.py 生成，修改 .arch 内的源图后用 --write 刷新。 -->",
             "本页由 [Mermaid 源图](../../.arch/) 生成。上层读边界与业务，下层读状态与协议。"
             "点击图下的证据可回到源码。详见[审查与治理规则](./V40架构与复杂度审查.md)。", ""]
    sections = []
    groups = {"系统与依赖": [], "业务主线": [], "关键机制": []}
    for path in models:
        if "/impl/" in path:
            groups["关键机制"].append(path)
        elif path.startswith("system/"):
            groups["系统与依赖"].append(path)
        else:
            groups["业务主线"].append(path)
    for title, paths in groups.items():
        lines.append("**" + title + "**　" + " · ".join(f'[{models[p][0]}](#{Path(p).stem})' for p in paths))
        lines.append("")
        sections.extend(paths)
    if len({Path(p).stem for p in sections}) != len(sections):
        raise ValueError("Diagram filenames must be unique across domains")
    for path in sections:
        title, note, body, links = models[path]
        refs = " · ".join(f"[{f.parent.name + '/pom' if f.name == 'pom.xml' else f.stem}](../../{f.as_posix()})"
                          for f in links)
        lines.extend([f'<a id="{Path(path).stem}"></a>', "", f"## {title}", "", note, "",
                      "~~~mermaid", body, "~~~", "", f"[源图](../../.arch/{path}) · {refs}", ""])
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="Refresh the Markdown view")
    parser.add_argument("--compiled", action="store_true", help="Compare with JDK 21 build output")
    args = parser.parse_args()
    models = dict(diagrams())
    modules, declared = coordinates()
    actual = module_edges(models["system/modules.mmd"][2], modules)
    same("diagram vs POM", declared, actual)
    if args.compiled:
        same("POM vs bytecode", declared, compiled_edges(modules))
        counts = check_order(models["trade/impl/order.mmd"][2], modules)
        print("Order: %d pairs, %d allowed, %d terminal states" % counts)
    content = reading_view(models)
    if args.write:
        VIEW.write_bytes(content.encode("utf-8"))
    elif not VIEW.exists() or VIEW.read_text(encoding="utf-8") != content:
        raise ValueError("Stale ADD view. Run python deploy/architecture/model.py --write")
    print(f"ADD: {len(models)} diagrams, {len(modules)} modules, {len(declared)} project edges")


if __name__ == "__main__":
    main()
