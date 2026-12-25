"""What GraalVM's agent saw in the tests, made into one list: native-list.py <what it wrote> <the jars> <where the list is>.
scripts/native-list.sh runs it. Left out is what is of the tests alone, and what is Hermod's own, which the build lists."""
import glob, json, os, sys, zipfile

seen, jars, to = sys.argv[1:4]
theirs, libraries = set(), []
for jar in sorted(glob.glob(jars + "/*.jar")):
    if os.path.basename(jar).startswith("hermod-"):
        continue
    libraries.append(os.path.basename(jar))
    theirs |= {n for n in zipfile.ZipFile(jar).namelist() if not n.endswith("/")}
JAVA = ("java.", "javax.", "jdk.", "sun.", "com.sun.")
PLAIN = ("boolean", "byte", "char", "short", "int", "long", "float", "double")


def wanted(kind):
    if not isinstance(kind, str):
        return False  # a proxy or a lambda: Hermod has none that is found by name, and by-name.txt would say so
    bare = kind.replace("[]", "")
    return bare.startswith(JAVA) or bare in PLAIN or bare.replace(".", "/") + ".class" in theirs


def file_wanted(r):
    if "bundle" in r:
        return r["bundle"].startswith(JAVA)
    name = r.get("glob", "")
    return "module" in r or name in theirs or name.startswith("META-INF/services/") and name.split("/")[-1].startswith(JAVA) or name == "simplelogger.properties"


types, files = {}, {}
all_seen = glob.glob(seen + "/**/reachability-metadata.json", recursive=True)
if not all_seen:
    sys.exit("the agent wrote nothing")
for f in all_seen:
    d = json.load(open(f))
    for r in d.get("reflection", []):
        if not wanted(r["type"]):
            continue
        one = types.setdefault(r["type"], {"type": r["type"]})
        for k, v in r.items():
            if isinstance(v, list):
                one[k] = sorted(one.get(k, []) + [x for x in v if x not in one.get(k, [])], key=lambda x: json.dumps(x, sort_keys=True))
            else:
                one[k] = one.get(k) or v
    for r in d.get("resources", []):
        if file_wanted(r):
            files[json.dumps(r, sort_keys=True)] = r
out = {"reflection": [types[t] for t in sorted(types)], "resources": [files[r] for r in sorted(files)]}
with open(to + "/theirs.json", "w") as f:
    f.write("{\n" + ",\n".join(' "%s": [\n%s\n ]' % (k, ",\n".join("  " + json.dumps(r) for r in v)) for k, v in out.items()) + "\n}\n")
with open(to + "/made-with.txt", "w") as f:
    f.write("# The libraries that theirs.json was made with. The build fails if it has others: ./scripts/native-list.sh makes both anew.\n" + "\n".join(libraries) + "\n")
print(f"{len(all_seen)} runs seen: {len(types)} types and {len(files)} files are in the list")
