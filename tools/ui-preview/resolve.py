#!/usr/bin/env python3
"""Мини-резолвер Maven/Gradle module metadata для JVM (desktop) варианта.
Скачивает jar-ы корневых артефактов и их runtime-зависимостей в ./libs."""
import hashlib, http.client, json, os, sys, re
from xml.etree import ElementTree as ET

connections = {}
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
    # Повторно используем соединение. Тайм-аут не должен навсегда стать «404» в кэше.
    google = path.startswith(("androidx/", "android/arch/", "com/android/", "com/google/android/"))
    host, prefix = ("dl.google.com", "/dl/android/maven2/") if google else ("repo.maven.apache.org", "/maven2/")
    for attempt in range(3):
        try:
            if host not in connections:
                connections[host] = http.client.HTTPSConnection(host, timeout=60)
            conn = connections[host]
            conn.request("GET", prefix + path)
            with conn.getresponse() as response:
                data = response.read()
                if response.status not in (200, 404):
                    raise OSError(f"{host}/{path}: HTTP {response.status}")
                if response.status == 404:
                    data = None
            with open(local + ".tmp", "wb") as f:
                f.write(data if data is not None else b"__404__")
            os.replace(local + ".tmp", local)
            return data
        except (OSError, http.client.HTTPException):
            conn = connections.pop(host, None)
            if conn: conn.close()
            if attempt == 2: raise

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
    if not re.fullmatch(r"[a-zA-Z0-9_][a-zA-Z0-9_.-]*", g) or ".." in g:
        raise ValueError(f"Недопустимая группа Maven: {g}")
    # Нативная библиотека нужной платформы явно указана в run.sh.
    if g == "org.jetbrains.skiko" and a == "skiko-awt-runtime-all":
        return
    key = (g, a)
    if key in resolved and vkey(resolved[key]) >= vkey(v):
        return
    resolved[key] = v
    meta_raw = fetch(base(g, a, v) + ".module")
    deps = []
    jar = None
    checksum = None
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
                if f["name"].endswith(".jar"):
                    jar = f["url"]
                    checksum = f.get("sha256")
    else:
        pom = fetch(base(g, a, v) + ".pom")
        if pom is None:
            print("MISSING", g, a, v, "via", " > ".join(chain), file=sys.stderr); return
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        root = ET.fromstring(pom)
        for d in root.findall("m:dependencies/m:dependency", ns):
            scope = (d.findtext("m:scope", default="compile", namespaces=ns))
            if scope not in ("compile", "runtime") or d.findtext("m:optional", namespaces=ns) == "true": continue
            dv = d.findtext("m:version", namespaces=ns)
            if not dv or "$" in dv: continue
            deps.append((d.findtext("m:groupId", namespaces=ns), d.findtext("m:artifactId", namespaces=ns), dv.strip("[]")))
        if root.findtext("m:packaging", default="jar", namespaces=ns) == "jar":
            jar = f"{a}-{v}.jar"
    deps_of[key] = (v, jar, checksum)
    for dg, da, dv in deps:
        need(dg, da, dv, chain + [f"{g}:{a}"])

roots = [l.split(":") for l in sys.argv[1:]]
for g, a, v in roots:
    need(g, a, v, [])
paths = []
for (g, a), v in sorted(resolved.items()):
    meta = deps_of.get((g, a))
    if not meta: continue
    _, jar, checksum = meta
    if not jar: continue
    url_path = f"{g.replace('.', '/')}/{a}/{v}/{jar}"
    # У JetBrains и AndroidX совпадают имена нескольких разных JAR.
    if "/" in jar or "\\" in jar or not jar.endswith(".jar"):
        raise ValueError(f"Недопустимое имя JAR: {jar}")
    group = os.path.join(LIBS, g)
    os.makedirs(group, exist_ok=True)
    out = os.path.join(group, jar)
    data = fetch(url_path)
    if data is None: raise OSError(f"Не найден {url_path}")
    if checksum and hashlib.sha256(data).hexdigest() != checksum:
        raise ValueError(f"Контрольная сумма не совпадает: {url_path}")
    with open(out + ".tmp", "wb") as f: f.write(data)
    os.replace(out + ".tmp", out)
    paths.append(out)
print("\n".join(paths))
