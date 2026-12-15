#!/usr/bin/env python3
"""Мини-резолвер Maven/Gradle module metadata для JVM (desktop) варианта.
Скачивает jar-ы корневых артефактов и их runtime-зависимостей в ./libs."""
import json, os, sys, urllib.request, re
from xml.etree import ElementTree as ET

REPOS = ["https://repo1.maven.org/maven2", "https://maven.google.com"]
BASE = os.environ.get("UI_PREVIEW_CACHE", os.path.join(os.path.dirname(os.path.abspath(__file__)), ".cache"))
CACHE = os.path.join(BASE, "http")
LIBS = os.path.join(BASE, "libs")
os.makedirs(CACHE, exist_ok=True); os.makedirs(LIBS, exist_ok=True)

def fetch(path):
    local = os.path.join(CACHE, path.replace("/", "_"))
    if os.path.exists(local):
        with open(local, "rb") as f:
            data = f.read()
        return None if data == b"__404__" else data
    for r in REPOS:
        try:
            with urllib.request.urlopen(f"{r}/{path}", timeout=60) as resp:
                data = resp.read()
                with open(local, "wb") as f: f.write(data)
                return data
        except Exception:
            continue
    with open(local, "wb") as f: f.write(b"__404__")
    return None

def vkey(v):
    parts = re.split(r"[.\-]", v)
    out = []
    for p in parts:
        out.append((0, int(p)) if p.isdigit() else (-1, p))
    return out

def base(g, a, v):
    return f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}"

def pick_variant(meta):
    vs = meta.get("variants", [])
    def score(v):
        at = v.get("attributes", {})
        s = 0
        if at.get("org.gradle.usage") in ("java-runtime", "kotlin-runtime"): s += 10
        if at.get("org.jetbrains.kotlin.platform.type") == "jvm": s += 5
        if at.get("org.gradle.category", "library") == "library": s += 1
        if at.get("org.gradle.jvm.environment") == "android": s -= 20
        if at.get("org.jetbrains.kotlin.platform.type") in ("androidJvm", "js", "native", "wasm"): s -= 50
        if "sources" in v.get("name", "").lower() or at.get("org.gradle.docstype"): s -= 100
        return s
    vs = sorted(vs, key=score, reverse=True)
    return vs[0] if vs else None

resolved = {}   # (g,a) -> version
deps_of = {}

def need(g, a, v, chain):
    key = (g, a)
    if key in resolved and vkey(resolved[key]) >= vkey(v):
        return
    resolved[key] = v
    meta_raw = fetch(base(g, a, v) + ".module")
    deps = []
    jar = None
    if meta_raw:
        meta = json.loads(meta_raw)
        var = pick_variant(meta)
        if var and "available-at" in var:
            at = var["available-at"]
            resolved.pop(key, None)
            need(at["group"], at["module"], at["version"], chain + [f"{g}:{a}"])
            return
        if var:
            for d in var.get("dependencies", []):
                ver = d.get("version", {})
                dv = ver.get("strictly") or ver.get("requires") or ver.get("prefers")
                if dv: deps.append((d["group"], d["module"], dv))
            for f in var.get("files", []):
                if f["name"].endswith(".jar"): jar = f["url"]
    else:
        pom = fetch(base(g, a, v) + ".pom")
        if pom is None:
            print("MISSING", g, a, v, "via", " > ".join(chain), file=sys.stderr); return
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        root = ET.fromstring(pom)
        for d in root.findall(".//m:dependencies/m:dependency", ns):
            scope = (d.findtext("m:scope", default="compile", namespaces=ns))
            if scope not in ("compile", "runtime") or d.findtext("m:optional", namespaces=ns) == "true": continue
            dv = d.findtext("m:version", namespaces=ns)
            if not dv or "$" in dv: continue
            deps.append((d.findtext("m:groupId", namespaces=ns), d.findtext("m:artifactId", namespaces=ns), dv.strip("[]")))
        jar = f"{a}-{v}.jar"
    deps_of[key] = (v, jar)
    for dg, da, dv in deps:
        need(dg, da, dv, chain + [f"{g}:{a}"])

roots = [l.split(":") for l in sys.argv[1:]]
for g, a, v in roots:
    need(g, a, v, [])
paths = []
for (g, a), v in sorted(resolved.items()):
    meta = deps_of.get((g, a))
    if not meta: continue
    _, jar = meta
    if not jar: continue
    url_path = f"{g.replace('.', '/')}/{a}/{v}/{jar}"
    out = os.path.join(LIBS, jar)
    if not os.path.exists(out):
        data = fetch(url_path)
        if data is None:
            print("NOJAR", url_path, file=sys.stderr); continue
        with open(out, "wb") as f: f.write(data)
    paths.append(out)
print("\n".join(paths))
