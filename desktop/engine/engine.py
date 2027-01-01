"""The engine inside Splatter. Finds where photos were taken (COLMAP), then makes a detailed point cloud, 3D model and map (OpenMVS).

Run in an empty working folder that holds job.json. Every path inside is short and plain, because the tools cannot open every folder name.
It writes the same files as OpenDroneMap, so the app reads both alike. Lines starting with "@" tell the app how far it is.
"""
import json, math, os, shutil, struct, subprocess, sys
import numpy as np


def say(part, text): print(f"@{part:.3f} {text}", flush=True)


def fail(text): print("!" + text, flush=True); sys.exit(2)


# ---------- Map coordinates ----------

def utm(lat, lon, zone=None):
    """Latitude and longitude to UTM metres (Krüger's series, good to a millimetre)."""
    zone = zone or int((lon + 180) // 6) % 60 + 1
    a, f = 6378137.0, 1 / 298.257223563; n = f / (2 - f); A = a / (1 + n) * (1 + n**2 / 4 + n**4 / 64)
    al = (n / 2 - 2 * n**2 / 3 + 5 * n**3 / 16, 13 * n**2 / 48 - 3 * n**3 / 5, 61 * n**3 / 240)
    p = math.radians(lat); l = math.radians(lon - (zone * 6 - 183)); e = 2 * math.sqrt(n) / (1 + n)
    t = math.sinh(math.atanh(math.sin(p)) - e * math.atanh(e * math.sin(p))); x = math.atan2(t, math.cos(l)); y = math.atanh(math.sin(l) / math.hypot(1, t))
    east = 500000 + 0.9996 * A * (y + sum(k * math.cos(2 * j * x) * math.sinh(2 * j * y) for j, k in enumerate(al, 1)))
    north = 0.9996 * A * (x + sum(k * math.sin(2 * j * x) * math.cosh(2 * j * y) for j, k in enumerate(al, 1)))
    return east, north + (0 if lat >= 0 else 1e7), zone


# ---------- Files ----------

KINDS = {"char": "i1", "int8": "i1", "uchar": "u1", "uint8": "u1", "short": "i2", "ushort": "u2", "int": "i4", "int32": "i4", "uint": "u4", "uint32": "u4", "float": "f4", "float32": "f4", "double": "f8", "float64": "f8"}


def read_points(path):
    """Positions and colours from a PLY. The tools add lists of cameras after the plain columns, so those are stepped over."""
    with open(path, "rb") as f: data = f.read()
    end = data.index(b"end_header\n") + 11; count = 0; cols = []; lists = []; inside = False
    for l in data[:end].decode("latin1").splitlines():
        w = l.split()
        if w[0] == "element": inside = w[1] == "vertex"; count = int(w[2]) if inside else count
        elif w[0] == "property" and inside:
            if w[1] == "list": lists.append((np.dtype("<" + KINDS[w[2]]), np.dtype("<" + KINDS[w[3]]).itemsize))
            else: cols.append((w[2], "<" + KINDS[w[1]]))
            if lists and w[1] != "list": raise ValueError("unexpected point cloud layout")
    t = np.dtype(cols)
    if not lists: v = np.frombuffer(data, t, count, end)
    else:
        starts = np.empty(count, np.int64); at = end; fmt = [({1: "B", 2: "<H", 4: "<I"}[k.itemsize], k.itemsize, s) for k, s in lists]
        for i in range(count):
            starts[i] = at; at += t.itemsize
            for c, k, s in fmt: at += k + struct.unpack_from(c, data, at)[0] * s
        raw = np.frombuffer(data, np.uint8); v = raw[starts[:, None] + np.arange(t.itemsize)].copy().view(t)[:, 0]
    return np.stack([v["x"], v["y"], v["z"]], 1).astype(np.float64), np.stack([v["red"], v["green"], v["blue"]], 1)


def write_points(path, p, c):
    v = np.empty(len(p), [("x", "<f4"), ("y", "<f4"), ("z", "<f4"), ("r", "u1"), ("g", "u1"), ("b", "u1")])
    v["x"], v["y"], v["z"] = p.T; v["r"], v["g"], v["b"] = c.T
    with open(path, "wb") as f:
        f.write(f"ply\nformat binary_little_endian 1.0\nelement vertex {len(p)}\nproperty float x\nproperty float y\nproperty float z\nproperty uchar red\nproperty uchar green\nproperty uchar blue\nend_header\n".encode()); f.write(v.tobytes())


def geo_keys(zone, south):
    """The GeoTIFF tags that say which map grid the numbers belong to."""
    code = (32700 if south else 32600) + zone
    return struct.pack("<16H", 1, 1, 0, 3, 1024, 0, 1, 1, 1025, 0, 1, 1, 3072, 0, 1, code)


def write_las(path, p, c, geo):
    lo, hi = p.min(0), p.max(0); off = np.floor(lo); n = len(p); keys = b""
    if geo: k = geo_keys(*geo); keys = struct.pack("<H16sHH32s", 0, b"LASF_Projection", 34735, len(k), b"") + k
    head = struct.pack("<4sHHIHH8sBB32s32sHHHIIBHI5I3d3d6d", b"LASF", 0, 0, 0, 0, 0, b"", 1, 2, b"Splatter", b"Splatter", 1, 2026, 227, 227 + len(keys), 1 if geo else 0, 2, 26, n, n, 0, 0, 0, 0, .001, .001, .001, *off, hi[0], lo[0], hi[1], lo[1], hi[2], lo[2])
    v = np.zeros(n, [("p", "<i4", 3), ("i", "<u2"), ("f", "u1"), ("c", "u1"), ("a", "i1"), ("u", "u1"), ("s", "<u2"), ("rgb", "<u2", 3)])
    v["p"] = np.round((p - off) * 1000); v["f"] = 9; v["rgb"] = c.astype(np.uint16) * 257
    with open(path, "wb") as f: f.write(head + keys + v.tobytes())


def write_tif(path, a, size, west, north, geo):
    """A GeoTIFF: heights as numbers, or a colour picture whose fourth layer is see-through where nothing was seen."""
    import zlib
    h, w = a.shape[:2]; bands = 1 if a.ndim == 2 else a.shape[2]; real = a.dtype == np.float32; rows = 64
    strips = [zlib.compress(a[y:y + rows].tobytes(), 6) for y in range(0, h, rows)]; tags = []; extra = b""; base = 8
    def tag(i, kind, vals):
        nonlocal extra
        raw = vals if isinstance(vals, bytes) else struct.pack("<" + {3: "H", 4: "I", 12: "d"}[kind] * len(vals), *vals); n = len(raw) // {2: 1, 3: 2, 4: 4, 12: 8}[kind]; tags.append((i, kind, n, raw))
    tag(256, 4, [w]); tag(257, 4, [h]); tag(258, 3, [32 if real else 8] * bands); tag(259, 3, [8]); tag(262, 3, [1 if bands == 1 else 2]); tag(273, 4, [0] * len(strips)); tag(277, 3, [bands]); tag(278, 4, [rows]); tag(279, 4, [len(s) for s in strips]); tag(284, 3, [1])
    if bands == 4: tag(338, 3, [2])
    tag(339, 3, [3 if real else 1] * bands); tag(33550, 12, [size, size, 0.0]); tag(33922, 12, [0.0, 0.0, 0.0, west, north, 0.0])
    if geo: tag(34735, 3, geo_keys(*geo))
    if real: tag(42113, 2, b"-9999\0")
    at = base + 2 + 12 * len(tags) + 4; long = sum(len(t[3]) + len(t[3]) % 2 for t in tags if len(t[3]) > 4); first = at + long; o = []
    for s in strips: o.append(first); first += len(s)
    out = struct.pack("<2sHIH", b"II", 42, base, len(tags))
    for i, kind, n, raw in tags:
        if i == 273: raw = struct.pack(f"<{len(o)}I", *o)
        if len(raw) <= 4: out += struct.pack("<HHI", i, kind, n) + raw.ljust(4, b"\0")
        else: out += struct.pack("<HHII", i, kind, n, at + len(extra)); extra += raw + b"\0" * (len(raw) % 2)
    with open(path, "wb") as f: f.write(out + b"\0\0\0\0" + extra); [f.write(s) for s in strips]


# ---------- Finding the cameras ----------

def opens_jpeg(cm):
    """COLMAP's own release for Intel Macs cannot open or save JPEG pictures, though other kinds work."""
    import tempfile; from PIL import Image
    with tempfile.TemporaryDirectory() as d:
        f = os.path.join(d, "a.jpg"); Image.new("RGB", (64, 48), (90, 120, 60)).save(f); return cm.Bitmap.read(f, True) is not None


def pictures(job):
    """The folder of pictures COLMAP works from. Where it cannot open JPEG, that is a folder of exact PNG copies."""
    import pycolmap as cm
    if opens_jpeg(cm): return "images"
    from concurrent.futures import ThreadPoolExecutor; from PIL import Image
    os.makedirs("plain", exist_ok=True); say(0, "getting the photos ready")
    def make(p):
        old = os.path.join("images", p["name"]); p["name"] = os.path.splitext(p["name"])[0] + ".png"; to = os.path.join("plain", p["name"])
        with Image.open(old) as i:
            e = i.getexif(); f = e.get_ifd(0x8769).get(0xA405); p["lens"] = (str(e.get(271)), str(e.get(272)), float(f or 0), *i.size)
            if not os.path.exists(to): i.convert("RGB").save(to + ".part", "PNG", compress_level=1); os.replace(to + ".part", to)
    with ThreadPoolExecutor(max(1, (os.cpu_count() or 2) - 1)) as t: list(t.map(make, job["photos"]))
    return "plain"


def look(cm, photos, folder, s):
    """Finds the details in every photo. PNG copies carry no lens or position, so those are given separately."""
    if folder == "images": cm.extract_features("db.db", folder, image_names=[p["name"] for p in photos], camera_model="RADIAL", sift_options=s, device=cm.Device.cpu); return
    groups = {}
    for p in photos: groups.setdefault(p["lens"], []).append(p["name"])
    for (make, kind, f35, w, h), names in groups.items():
        # Photos from one lens share it, as COLMAP does itself when it can read the details.
        o = cm.ImageReaderOptions(); known = kind != "None" and f35 > 0
        if known: o.camera_params = f"{f35 / 35 * max(w, h)},{w / 2},{h / 2},0,0"
        cm.extract_features("db.db", folder, image_names=names, camera_mode=cm.CameraMode.SINGLE if known else cm.CameraMode.PER_IMAGE, camera_model="RADIAL", reader_options=o, sift_options=s, device=cm.Device.cpu)
    priors(cm, photos)


def list_photos(cm, photos, folder):
    """Puts the photos and their lenses in the list, without looking at them yet."""
    cm.Database("db.db").close()
    if folder == "images": cm.import_images("db.db", folder, camera_mode=cm.CameraMode.AUTO, image_names=[p["name"] for p in photos], options=radial(cm)); priors(cm, photos); return
    groups = {}
    for p in photos: groups.setdefault(p["lens"], []).append(p["name"])
    for (make, kind, f35, w, h), names in groups.items():
        o = radial(cm); known = kind != "None" and f35 > 0
        if known: o.camera_params = f"{f35 / 35 * max(w, h)},{w / 2},{h / 2},0,0"
        cm.import_images("db.db", folder, camera_mode=cm.CameraMode.SINGLE if known else cm.CameraMode.PER_IMAGE, image_names=names, options=o)
    priors(cm, photos)


def radial(cm): o = cm.ImageReaderOptions(); o.camera_model = "RADIAL"; return o


def priors(cm, photos):
    db = cm.Database("db.db")
    try:
        ids = {i.name: i.image_id for i in db.read_all_images()}
        for p in photos:
            if p.get("lat") is not None and p["name"] in ids and not db.exists_pose_prior(ids[p["name"]]): db.write_pose_prior(ids[p["name"]], cm.PosePrior(np.array([p["lat"], p["lon"], p.get("alt") or 0.0]), cm.PosePriorCoordinateSystem.WGS84))
    finally: db.close()


def pairs(g): return {(min(a, b), max(a, b)) for a, b in g.all_pairs() if a != b}


# Plain things such as sheets, walls and snow have only faint detail, and the usual settings find too little of it to
# match. Ordinary photos give thousands of details each, so fewer than this means the photos are that kind.
FEW = 2000


def typical_details():
    """How many details the middle photo gave."""
    import sqlite3
    c = sqlite3.connect("db.db")
    try: n = sorted(r[0] for r in c.execute("SELECT rows FROM keypoints"))
    finally: c.close()
    return n[len(n) // 2] if n else 0


def find_cameras(job, folder):
    # A closed app starts again here, so finished steps are not repeated.
    if os.path.exists("cameras.done"):
        os.makedirs("out/opensfm", exist_ok=True); shutil.copy("recon.json", "out/opensfm/reconstruction.json"); say(.6, "carrying on")
        with open("cameras.done") as f: return json.load(f)
    import pycolmap as cm
    photos = job["photos"]; names = [p["name"] for p in photos]; q = job["quality"]; n = len(names); cpu = max(1, (os.cpu_count() or 2) - 1)
    import share; fleet = os.environ.get("SPLATTER_FLEET")
    say(0, "looking at the photos")
    def look_at_all(faint):
        if fleet: share.look(cm, photos, folder, job, faint)
        else: look(cm, photos, folder, share.feature_settings(cm, q, faint=faint))
    # The note keeps a closed app from mixing the two ways of looking.
    faint = os.path.exists("faint"); look_at_all(faint)
    if not faint and typical_details() < FEW:
        print(f"Little detail ({typical_details()} in a typical photo), so looking again for fainter detail", flush=True); say(0, "looking closer at plain surfaces")
        if os.path.exists("db.db"): os.remove("db.db")
        shutil.rmtree("share", True); open("faint", "w").close(); faint = True; look_at_all(faint)
    # Comparing a second time, along the lines the first answer gives, is slower but places far more of the plain photos.
    say(.15, "comparing the photos"); m = cm.SiftMatchingOptions(); m.use_gpu = False; m.guided_matching = faint
    m.num_threads = share.guided_cores("db.db") if faint else cpu
    placed = [p for p in photos if p.get("lat") is not None]
    flat = job["task"] == "map"  # straight-down photos only share ground with their close neighbours
    if n > (40 if flat else 120) and len(placed) > n * .9:
        o = cm.SpatialMatchingOptions(); o.max_num_neighbors = 24 if flat else 40; o.max_distance = 1e4; o.ignore_z = True
        if fleet: share.match(cm, pairs(cm.SpatialPairGenerator(o, cm.Database("db.db"))), faint)
        else: cm.match_spatial("db.db", sift_options=m, matching_options=o, device=cm.Device.cpu)
    elif n > 300:
        o = cm.SequentialMatchingOptions(); o.overlap = 20; o.quadratic_overlap = True
        if fleet: share.match(cm, pairs(cm.SequentialPairGenerator(o, cm.Database("db.db"))), faint)
        else: cm.match_sequential("db.db", sift_options=m, matching_options=o, device=cm.Device.cpu)
    elif fleet: share.match(cm, pairs(cm.ExhaustivePairGenerator(cm.ExhaustiveMatchingOptions(), cm.Database("db.db"))), faint)
    else: cm.match_exhaustive("db.db", sift_options=m, device=cm.Device.cpu)
    say(.3, "working out where each photo was taken"); os.makedirs("sparse", exist_ok=True); done = [2]
    def one(): done[0] += 1; say(.3 + .3 * min(1, done[0] / n), f"placing photo {min(done[0], n)} of {n}")
    o = cm.IncrementalPipelineOptions(); o.num_threads = cpu; o.ba_use_gpu = False
    found = cm.incremental_mapping("db.db", folder, "sparse", options=o, next_image_callback=one)
    if not found: fail("The photos could not be matched. This usually means too little overlap or blur.")
    r = max(found.values(), key=lambda x: x.num_reg_images()); where = None
    if r.num_reg_images() < 3: fail("Too few photos fit together. They need more overlap.")
    if len(placed) >= 3 and job["mode"] == "DJI":
        zone = utm(placed[0]["lat"], placed[0]["lon"])[2]; P = np.array([[*utm(p["lat"], p["lon"], zone)[:2], p.get("alt") or 0.0] for p in placed]); off = np.array([*np.floor(np.median(P[:, :2], 0)), 0.0])
        ro = cm.RANSACOptions(); ro.max_error = 12.0
        t = cm.align_reconstruction_to_locations(r, [p["name"] for p in placed], P - off, 3, ro)
        if t is not None: r.transform(t); where = {"zone": zone, "south": placed[0]["lat"] < 0, "off": off.tolist()}
    shutil.rmtree("model", True); os.makedirs("model"); r.write("model")
    cams = {}; shots = {}; real = {p["name"]: p.get("real", p["name"]) for p in photos}
    for i, c in r.cameras.items(): f, cx, cy, k1, k2 = c.params; b = max(c.width, c.height); cams[str(i)] = {"projection_type": "perspective", "width": c.width, "height": c.height, "focal": f / b, "k1": k1, "k2": k2}
    for i in r.images.values():
        if not i.has_pose: continue
        w = i.cam_from_world() if callable(i.cam_from_world) else i.cam_from_world; a = w.rotation.quat; a = a if a[3] >= 0 else -a; v = np.linalg.norm(a[:3]); g = 2 * math.atan2(v, a[3])
        shots[real[i.name]] = {"camera": str(i.camera_id), "rotation": (a[:3] * (g / v if v > 1e-12 else 2)).tolist(), "translation": w.translation.tolist()}
    pts = {str(k): {"coordinates": p.xyz.tolist(), "color": [int(x) for x in p.color]} for k, p in r.points3D.items()}
    with open("recon.json", "w") as f: json.dump([{"cameras": cams, "shots": shots, "points": pts}], f)
    os.makedirs("out/opensfm", exist_ok=True); shutil.copy("recon.json", "out/opensfm/reconstruction.json")
    with open("cameras.done", "w") as f: json.dump(where, f)
    print(f"{len(shots)} of {n} photos, {len(pts)} points, map position {where}", flush=True)
    return where


# ---------- Points, surface and colour ----------

def tool(name, *args):
    exe = os.path.join(os.environ["SPLATTER_TOOLS"], name + (".exe" if os.name == "nt" else ""))
    print("Running", name, *args, flush=True); r = subprocess.run([exe, *map(str, args), "-v", "1"], stdout=sys.stdout, stderr=subprocess.STDOUT)
    if r.returncode: fail(f"Making the 3D points failed ({name}, {r.returncode}). The computer may have run out of memory. Try a lower quality.")


def dense(job, folder):
    if os.path.exists("dense.done"): return
    import pycolmap as cm
    say(.62, "straightening the photos"); shutil.rmtree("dense", True); o = cm.UndistortCameraOptions(); o.max_image_size = ({"low": 1600, "medium": 4000, "high": 5500} if job["task"] == "map" else {"low": 1600, "medium": 2400, "high": 4000})[job["detail"]]  # a map takes its colour from these
    cm.undistort_images("dense", "model", folder, undistort_options=o)
    # A map only needs heights good to a few centimetres. These settings are more than twice as quick and gave the same heights to 1 cm for most of the ground.
    light = ["--number-views", 4, "--geometric-iters", 0, "--iters", 2, "--sub-resolution-levels", 1] if job["task"] == "map" and job["detail"] != "high" else []
    tool("InterfaceCOLMAP", "-i", "dense", "-o", "scene.mvs", "--image-folder", "images")
    fine = ["--resolution-level", 2 if job["task"] == "map" and job["detail"] == "medium" else 1, "--min-resolution", 320]
    say(.66, "making detailed 3D points")
    if os.environ.get("SPLATTER_FLEET"): import share; share.depths(cm, [*fine, *light]); say(.75, "joining the 3D points")
    tool("DensifyPointCloud", "scene.mvs", "-o", "dense.mvs", *fine, "--crop-to-roi", 0, "--max-threads", max(1, (os.cpu_count() or 2) - 1), *light)
    open("dense.done", "w").close()


def check():
    """Starts every part once."""
    import pycolmap, PIL, sqlite3, surface, flat, share
    for t in ("InterfaceCOLMAP", "DensifyPointCloud", "ReconstructMesh", "TextureMesh"):
        r = subprocess.run([os.path.join(os.environ["SPLATTER_TOOLS"], t + (".exe" if os.name == "nt" else "")), "--help"], capture_output=True, cwd=__import__("tempfile").mkdtemp())
        if r.returncode not in (0, 1): fail(f"{t} does not start here ({r.returncode}): {(r.stderr or r.stdout)[-400:]}")
    if not opens_jpeg(pycolmap): print("COLMAP cannot open JPEG here, so it gets PNG copies")
    print(f"COLMAP {pycolmap.__version__} and OpenMVS start")


if __name__ == "__main__":
    # The app starts Python closed off from other copies on the computer, so say where the second file is.
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__))); sys.modules.setdefault("engine", sys.modules["__main__"])
    if "--check" in sys.argv: check(); sys.exit()
    if "--unit" in sys.argv: import share; share.do_unit(); sys.exit()
    with open("job.json", encoding="utf-8") as f: job = json.load(f)
    folder = pictures(job); where = find_cameras(job, folder)
    if job["task"] == "map" and not where: fail("These photos do not say where they were taken, so they cannot be made into a map. Try a splat.")
    dense(job, folder); p, c = read_points("dense.ply")
    if not len(p): fail("No 3D points could be made from these photos. They need more overlap.")
    os.makedirs("out/odm_filterpoints", exist_ok=True); write_points("out/odm_filterpoints/point_cloud.ply", p, c); print(len(p), "points", flush=True)
    if job["task"] == "model":
        import surface; surface.build(job, where, p, c, tool)
    elif job["task"] == "map":
        import flat; flat.build(where, p, c)
    say(1, "done")
