"""Splits the slow steps into pieces that other computers can do.

The main computer writes a list of pieces and waits. Splatter hands them out, and every computer, this one included, does each piece
with `engine.py --unit` in its own folder. A piece only ever reads and writes the files named in its list.
"""
import json, math, os, shutil, struct, sys
import numpy as np


def cores(each=1.2):
    """How many photos to work on at once: one core is left free, and each needs about [each] GB."""
    n = max(1, (os.cpu_count() or 2) - 1); gb = float(os.environ.get("SPLATTER_MEMORY") or 0)
    return n if gb <= 0 else max(1, min(n, int((gb - 2) / each)))


def hand_out(step, units):
    """Asks Splatter to get these done, and returns once every file is here."""
    os.makedirs("share", exist_ok=True); name = f"share/{step}.json"
    with open(name, "w") as f: json.dump(units, f)
    print(f">{name}", flush=True); a = sys.stdin.readline().strip()
    if a != "ok": from engine import fail; fail(a or "Splatter stopped.")


# ---------- What the photos show ----------

def guided_cores(db):
    """How many pairs to compare a second time at once. It needs memory for every detail of one photo against every
    detail of the other: about 1.5 GB for each core with 10,000 details in a photo."""
    import sqlite3
    c = sqlite3.connect(db)
    try: most = c.execute("SELECT MAX(rows) FROM keypoints").fetchone()[0] or 0
    finally: c.close()
    return cores(max(.5, 1.5 * (most / 10000) ** 2))


def feature_settings(cm, q, threads=None, faint=False):
    size, feats = {"low": (1600, 6000), "medium": (2400, 8000), "high": (3200, 10000)}[q]
    s = cm.SiftExtractionOptions(); s.max_image_size = size; s.max_num_features = feats; s.use_gpu = False
    if faint: s.peak_threshold = 0.002  # the usual is 0.0067, which passes over creases in a white sheet. Much lower fills memory
    s.num_threads = threads or min(cores({"low": .6, "medium": 1.2, "high": 2.0}[q]), 4 if q == "high" else 999); return s


def look(cm, photos, folder, job, faint=False):
    """The same as looking at every photo here, but shared out."""
    names = [p["name"] for p in photos]; os.makedirs("share/features", exist_ok=True)
    out = lambda n: f"share/features/{n[:-4]}.npz"
    size = 6 if job["quality"] == "high" else 8; todo = [n for n in names if not os.path.exists(out(n))]
    # Pieces carry the JPEG photos. A computer that cannot open those makes its own copies.
    units = [{"id": f"look-{i // size}", "kind": "look", "title": "Looking at photos", "weight": len(t), "files": {f"images/{n[:-4]}.jpg": f"images/{n[:-4]}.jpg" for n in t}, "out": {out(n)[6:]: out(n) for n in t}, "spec": {"quality": job["quality"], "faint": faint}} for i in range(0, len(todo), size) for t in [todo[i:i + size]]]
    if units: hand_out("look", units)
    if os.path.exists("db.db"): os.remove("db.db")
    from engine import list_photos
    list_photos(cm, photos, folder); db = cm.Database("db.db")
    try:
        ids = {i.name: i.image_id for i in db.read_all_images()}
        for n in names: put_features(db, ids[n], out(n))
    finally: db.close()


def put_features(db, i, path):
    with np.load(path, allow_pickle=False) as z: db.write_keypoints(i, z["k"].astype(np.float32)); db.write_descriptors(i, z["d"].astype(np.uint8))


def do_look(cm, spec):
    from engine import opens_jpeg
    names = sorted(os.listdir("images")); folder = "images"
    if not opens_jpeg(cm):
        from PIL import Image; os.makedirs("plain"); folder = "plain"
        for n in names: Image.open("images/" + n).convert("RGB").save("plain/" + n[:-4] + ".png", "PNG", compress_level=1)
        names = [n[:-4] + ".png" for n in names]
    cm.extract_features("u.db", folder, image_names=names, camera_model="RADIAL", sift_options=feature_settings(cm, spec["quality"], faint=spec.get("faint", False)), device=cm.Device.cpu)
    os.makedirs("features", exist_ok=True); db = cm.Database("u.db")
    try:
        for i in db.read_all_images(): np.savez(f"features/{i.name[:-4]}.npz", k=db.read_keypoints(i.image_id), d=db.read_descriptors(i.image_id))
    finally: db.close()


# ---------- Which photos show the same place ----------

def match(cm, pairs, faint=False):
    """Compares the pairs of photos (by number in db.db). The answers go into db.db, as if it had been done here."""
    db = cm.Database("db.db")
    try: names = {i.image_id: i.name for i in db.read_all_images()}
    finally: db.close()
    if not pairs: return
    # Neighbouring photos together, so that each piece needs few photos.
    block = 16; groups = {}
    for a, b in sorted((min(p), max(p)) for p in pairs): groups.setdefault((a // block, b // block), []).append((a, b))
    pieces = []; now = []
    for g in groups.values():
        now += g
        if len(now) >= 120: pieces.append(now); now = []
    if now: pieces.append(now)
    pack_list("share/list.db"); feat = lambda i: f"features/{names[i][:-4]}.npz"; units = []
    for k, p in enumerate(pieces):
        out = f"share/pairs-{k}.npz"
        if os.path.exists(out): continue
        units.append({"id": f"match-{k}", "kind": "match", "title": "Comparing photos", "weight": len(p), "files": {"list.db": "share/list.db", **{feat(i): "share/" + feat(i) for i in sorted({i for q in p for i in q})}}, "out": {"pairs.npz": out}, "spec": {"pairs": p, "faint": faint}})
    if units: hand_out("match", units)
    db = cm.Database("db.db")
    try:
        for k, p in enumerate(pieces): put_pairs(cm, db, f"share/pairs-{k}.npz", {tuple(x) for x in p})
    finally: db.close()


def pack_list(to):
    """The list of photos and lenses, without what they show."""
    import sqlite3
    shutil.copy("db.db", to); c = sqlite3.connect(to)
    with c: [c.execute(f"DELETE FROM {t}") for t in ("keypoints", "descriptors", "matches", "two_view_geometries")]
    c.execute("VACUUM"); c.close()


GEO = ("F", "E", "H")


def do_match(cm, spec):
    import sqlite3
    want = {tuple(p) for p in spec["pairs"]}; used = sorted({i for p in want for i in p}); shutil.copy("list.db", "u.db")
    c = sqlite3.connect("u.db"); q = ",".join(map(str, used)); names = dict(c.execute("SELECT image_id, name FROM images"))
    with c:
        tables = {r[0] for r in c.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        c.execute(f"DELETE FROM images WHERE image_id NOT IN ({q})")
        if "pose_priors" in tables: c.execute("DELETE FROM pose_priors")
        if "frames" in tables:
            c.execute(f"DELETE FROM frame_data WHERE data_id NOT IN ({q})"); c.execute("DELETE FROM frames WHERE frame_id NOT IN (SELECT frame_id FROM frame_data)")
    c.close(); db = cm.Database("u.db"); none = np.zeros((0, 2), np.uint32)
    try:
        for i in used: put_features(db, i, f"features/{names[i][:-4]}.npz")
        # COLMAP skips pairs that already have an answer, so empty answers leave out the ones nobody asked for.
        for n, a in enumerate(used):
            for b in used[n + 1:]:
                if (a, b) not in want: db.write_matches(a, b, none); db.write_two_view_geometry(a, b, cm.TwoViewGeometry())
    finally: db.close()
    m = cm.SiftMatchingOptions(); m.use_gpu = False; m.guided_matching = spec.get("faint", False); m.num_threads = guided_cores("u.db") if m.guided_matching else max(1, (os.cpu_count() or 2) - 1); cm.match_exhaustive("u.db", sift_options=m, device=cm.Device.cpu)
    out = {}; db = cm.Database("u.db")
    try:
        for a, b in sorted(want):
            if not db.exists_matches(a, b): continue
            k = f"{a}_{b}_"; out[k + "m"] = db.read_matches(a, b)
            if db.exists_inlier_matches(a, b):
                g = db.read_two_view_geometry(a, b); out[k + "c"] = np.array(int(g.config)); out[k + "i"] = g.inlier_matches
                for n in GEO:
                    v = getattr(g, n)
                    if v is not None: out[k + n] = v
                if g.cam2_from_cam1 is not None: out[k + "t"] = g.cam2_from_cam1.matrix()
    finally: db.close()
    np.savez_compressed("pairs.npz", **out)


def put_pairs(cm, db, path, want):
    with np.load(path, allow_pickle=False) as z:
        have = set(z.files)
        for a, b in sorted(want):
            k = f"{a}_{b}_"
            if k + "m" not in have or db.exists_matches(a, b): continue
            db.write_matches(a, b, z[k + "m"].astype(np.uint32))
            if k + "c" not in have: continue
            g = cm.TwoViewGeometry(); g.config = int(z[k + "c"]); g.inlier_matches = z[k + "i"].astype(np.uint32)
            for n in GEO:
                if k + n in have: setattr(g, n, z[k + n])
            if k + "t" in have: g.cam2_from_cam1 = cm.Rigid3d(z[k + "t"])
            db.write_two_view_geometry(a, b, g)


# ---------- How far away everything is ----------

def depth_name(i): return f"depth{i:04d}.dmap"


def depth_ids(path):
    """The photos one depth map was made from, the first being its own. None if the file is damaged."""
    try:
        with open(path, "rb") as f:
            h = f.read(30); n = struct.unpack_from("<H", h, 28)[0]; f.seek(n, 1); k = struct.unpack("<I", f.read(4))[0]
            return struct.unpack(f"<{k}I", f.read(4 * k)) if h[:2] == b"DR" and 0 < k < 1000 else None
    except (OSError, struct.error): return None


def depths(cm, args):
    """Makes the first depth map of every photo. DensifyPointCloud then finds them and carries on from there."""
    r = cm.Reconstruction("model"); ims = {i: m for i, m in r.images.items() if m.has_pose}; ids = sorted(ims)
    see = {i: {p.point3D_id for p in ims[i].points2D if p.has_point3D()} for i in ids}
    near = {i: [j for _, j in sorted(((len(see[i] & see[j]), j) for j in ids if j != i), reverse=True)[:20]] for i in ids}
    file = lambda i: os.path.join("dense/images", ims[i].name); from PIL import Image
    sizes = {}
    for i in ids:
        with Image.open(file(i)) as f: sizes[i] = f.size
    # Keep photos of the same place together, so a computer needs fewer of its neighbours.
    todo = [i for i in ids if depth_ids(depth_name(i)) is None]; left = set(todo); groups = []; at = None; size = 6
    while left:
        at = next((j for j in near.get(at, []) if j in left), None) or min(left); g = [at]; left.discard(at)
        for j in near[at]:
            if len(g) < size and j in left: g.append(j); left.discard(j)
        groups.append(g)
    units = []
    for k, g in enumerate(groups):
        need = sorted(set(g) | {j for i in g for j in near[i]})
        units.append({"id": f"depth-{k}", "kind": "depth", "title": "Measuring depth", "weight": len(g), "files": {"scene.mvs": "scene.mvs", **{file(i).replace(os.sep, "/"): file(i).replace(os.sep, "/") for i in need}},
            "out": {depth_name(i): depth_name(i) for i in g}, "spec": {"args": args, "make": g, "all": {str(i): [ims[i].name, *sizes[i]] for i in ids}}})
    if units: hand_out("depth", units)
    # A map that leaned on a photo its computer did not have is made again here.
    for u in units:
        have = {i for i in ids if file(i).replace(os.sep, "/") in u["files"]}
        for i in u["spec"]["make"]:
            got = depth_ids(depth_name(i))
            if got is None or got[0] != i or not set(got) <= have:
                if os.path.exists(depth_name(i)): os.remove(depth_name(i))
                print("Making depth", i, "again", flush=True)


LIMITS = {"--resolution-level": (0, 6), "--min-resolution": (16, 10000), "--number-views": (0, 20), "--iters": (1, 10), "--sub-resolution-levels": (0, 6)}


def do_depth(spec):
    from PIL import Image; from engine import tool
    make = {int(i) for i in spec["make"]}; os.makedirs("dense/images", exist_ok=True)
    for i, (name, w, h) in spec["all"].items():
        to = "dense/images/" + os.path.basename(name)
        # Every photo in the scene must open, so the ones that are not needed here are small and blank.
        if not os.path.exists(to): Image.new("RGB", (max(64, w // 16), max(64, h // 16))).save(to)
        # An existing depth map is left alone, so empty ones mark the photos that are not ours.
        if int(i) not in make: open(depth_name(int(i)), "w").close()
    a = spec["args"]; args = []
    for k, v in zip(a[::2], a[1::2]):
        if k in LIMITS: args += [k, min(LIMITS[k][1], max(LIMITS[k][0], int(v)))]
    tool("DensifyPointCloud", "scene.mvs", "-o", "dense.mvs", "--fusion-mode", 1, "--geometric-iters", 0, "--crop-to-roi", 0, "--max-threads", max(1, (os.cpu_count() or 2) - 1), *args)


def do_unit():
    """Does the one piece described by unit.json in this folder."""
    with open("unit.json", encoding="utf-8") as f: u = json.load(f)
    k = u["kind"]
    if k == "depth": do_depth(u["spec"]); return
    import pycolmap as cm
    {"look": do_look, "match": do_match}[k](cm, u["spec"])
