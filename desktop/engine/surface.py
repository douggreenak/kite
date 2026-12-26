"""Turns the detailed points into a coloured 3D model, an aerial map and height maps."""
import io, json, os, struct
import numpy as np
from engine import say, fail, write_las, write_tif


def pack_glb(path, to):
    """Puts the pictures inside the model, so it is one file that opens anywhere."""
    from PIL import Image
    Image.MAX_IMAGE_PIXELS = None
    with open(path, "rb") as f: d = f.read()
    n = struct.unpack_from("<I", d, 12)[0]; g = json.loads(d[20:20 + n]); body = bytearray(d[28 + n:28 + n + g["buffers"][0]["byteLength"]])
    for i in g["images"]:
        if "uri" not in i: continue
        o = io.BytesIO(); Image.open(i.pop("uri")).convert("RGB").save(o, "JPEG", quality=92); body += b"\0" * (-len(body) % 4)
        g["bufferViews"].append({"buffer": 0, "byteOffset": len(body), "byteLength": len(o.getvalue())}); body += o.getvalue(); i["bufferView"] = len(g["bufferViews"]) - 1; i["mimeType"] = "image/jpeg"
    body += b"\0" * (-len(body) % 4); g["buffers"][0]["byteLength"] = len(body); j = json.dumps(g).encode(); j += b" " * (-len(j) % 4)
    with open(to, "wb") as f: f.write(struct.pack("<4sII", b"glTF", 2, 28 + len(j) + len(body)) + struct.pack("<I4s", len(j), b"JSON") + j + struct.pack("<I4s", len(body), b"BIN\0") + body)


def read_glb(path):
    """Triangles, their places in the pictures, and the pictures themselves."""
    from PIL import Image
    Image.MAX_IMAGE_PIXELS = None
    with open(path, "rb") as f: d = f.read()
    n = struct.unpack_from("<I", d, 12)[0]; g = json.loads(d[20:20 + n]); b = d[28 + n:]; parts = []
    def get(i):
        a = g["accessors"][i]; v = g["bufferViews"][a["bufferView"]]; k = {"SCALAR": 1, "VEC2": 2, "VEC3": 3}[a["type"]]; t = {5121: "u1", 5123: "<u2", 5125: "<u4", 5126: "<f4"}[a["componentType"]]; w = k * np.dtype(t).itemsize; s = v.get("byteStride", w); o = v.get("byteOffset", 0) + a.get("byteOffset", 0)
        if s == w: return np.frombuffer(b, t, a["count"] * k, o).reshape(-1, k)
        return np.stack([np.frombuffer(b, t, k, o + s * i) for i in range(a["count"])])
    pics = []
    for i in g.get("images", []):
        v = g["bufferViews"][i["bufferView"]]; o = v.get("byteOffset", 0); pics.append(np.asarray(Image.open(io.BytesIO(b[o:o + v["byteLength"]])).convert("RGB")))
    for m in g["meshes"]:
        for p in m["primitives"]:
            xyz = get(p["attributes"]["POSITION"]).astype(np.float64); uv = get(p["attributes"]["TEXCOORD_0"]).astype(np.float64); f = get(p["indices"]).reshape(-1, 3) if "indices" in p else np.arange(len(xyz)).reshape(-1, 3)
            parts.append((xyz, uv, f, pics[g["textures"][g["materials"][p["material"]]["pbrMetallicRoughness"]["baseColorTexture"]["index"]]["source"]]))
    return parts


def from_above(parts, size, west, north, w, h):
    """Looks straight down on the model: the height and colour of the highest surface in every square."""
    top = np.full(w * h, -np.inf, np.float32); rgb = np.zeros((w * h, 3), np.uint8)
    for xyz, uv, faces, pic in parts:
        x = (xyz[:, 0] - west) / size - .5; y = (north - xyz[:, 1]) / size - .5; ph, pw = pic.shape[:2]
        X, Y, Z = x[faces], y[faces], xyz[:, 2][faces]; U, V = uv[:, 0][faces], uv[:, 1][faces]
        x0 = np.clip(np.ceil(X.min(1)), 0, w).astype(np.int64); x1 = np.clip(np.floor(X.max(1)), -1, w - 1).astype(np.int64); y0 = np.clip(np.ceil(Y.min(1)), 0, h).astype(np.int64); y1 = np.clip(np.floor(Y.max(1)), -1, h - 1).astype(np.int64)
        nx = np.maximum(0, x1 - x0 + 1); cells = nx * np.maximum(0, y1 - y0 + 1); D = (Y[:, 1] - Y[:, 2]) * (X[:, 0] - X[:, 2]) + (X[:, 2] - X[:, 1]) * (Y[:, 0] - Y[:, 2])
        use = np.flatnonzero((cells > 0) & (np.abs(D) > 1e-12)); ends = np.cumsum(cells[use]); at = 0
        while at < len(use):
            upto = max(at + 1, int(np.searchsorted(ends, (ends[at - 1] if at else 0) + 4_000_000))); t = use[at:upto]; at = upto
            k = np.repeat(t, cells[t]); first = np.repeat(np.cumsum(cells[t]) - cells[t], cells[t]); j = np.arange(len(k)) - first
            px = x0[k] + j % nx[k]; py = y0[k] + j // nx[k]
            a = ((Y[k, 1] - Y[k, 2]) * (px - X[k, 2]) + (X[k, 2] - X[k, 1]) * (py - Y[k, 2])) / D[k]; b = ((Y[k, 2] - Y[k, 0]) * (px - X[k, 2]) + (X[k, 0] - X[k, 2]) * (py - Y[k, 2])) / D[k]; c = 1 - a - b
            ok = (a >= -1e-6) & (b >= -1e-6) & (c >= -1e-6); k, a, b, c, i = k[ok], a[ok], b[ok], c[ok], (py * w + px)[ok]
            z = (a * Z[k, 0] + b * Z[k, 1] + c * Z[k, 2]).astype(np.float32); o = np.lexsort((z, i)); last = np.r_[i[o][1:] != i[o][:-1], True] if len(o) else np.zeros(0, bool); o = o[last]; o = o[z[o] > top[i[o]]]
            k, a, b, c, i = k[o], a[o], b[o], c[o], i[o]; top[i] = z[o]
            u = np.clip((a * U[k, 0] + b * U[k, 1] + c * U[k, 2]) * pw, 0, pw - 1).astype(int); v = np.clip((a * V[k, 0] + b * V[k, 1] + c * V[k, 2]) * ph, 0, ph - 1).astype(int); rgb[i] = pic[v, u]
    return top.reshape(h, w), rgb.reshape(h, w, 3)


def slide(a, r, low):
    """The lowest or highest value within r squares, first across and then down."""
    f = np.minimum if low else np.maximum
    for axis in (0, 1):
        b = a; reach = 0
        while reach < r:
            s = min(r - reach, reach + 1 if reach else 1); n = b.copy(); m = np.moveaxis(n, axis, 0); o = np.moveaxis(b, axis, 0); m[s:] = f(m[s:], o[:-s]); m[:-s] = f(m[:-s], o[s:]); b = n; reach += s
        a = b
    return a


def fill(a, known):
    """Fills gaps from their neighbours, coarse to fine."""
    if known.all() or min(a.shape) < 2: return np.where(known, a, a[known].mean() if known.any() else 0).astype(np.float32)
    h, w = a.shape; A = np.where(known, a, 0); H, W = (h + 1) // 2, (w + 1) // 2; s = np.zeros((H, W)); c = np.zeros((H, W))
    for y in (0, 1):
        for x in (0, 1): q = A[y::2, x::2]; s[:q.shape[0], :q.shape[1]] += q; k = known[y::2, x::2]; c[:q.shape[0], :q.shape[1]] += k
    small = fill(s / np.maximum(c, 1), c > 0); g = np.where(known, a, np.repeat(np.repeat(small, 2, 0), 2, 1)[:h, :w]).astype(np.float32)
    for _ in range(12): e = np.pad(g, 1, mode="edge"); g = np.where(known, a, (e[:-2, 1:-1] + e[2:, 1:-1] + e[1:-1, :-2] + e[1:-1, 2:]) / 4).astype(np.float32)
    return g


def ground(top, known, size):
    """Bare ground: slowly wider openings remove anything that stands up more steeply than ground can."""
    g = fill(top, known); keep = known.copy(); r = 1; z = g
    while r * size <= 12:
        o = slide(slide(z, r, True), r, False); keep &= (z - o) <= .15 + .3 * r * size; z = o; r *= 2
    return fill(top, keep)


def build(job, where, p, c, tool):
    q = job["detail"]; os.makedirs("out/odm_texturing", exist_ok=True)
    say(.8, "making the surface"); tool("ReconstructMesh", "dense.mvs", "-p", "dense.ply", "-o", "mesh.ply", "--target-face-num", {"low": 200000, "medium": 400000, "high": 900000}[q], "--crop-to-roi", 0, "--smooth", 1, "--remove-spurious", 60)  # the usual clean-up removes trees
    say(.87, "adding colour"); tool("TextureMesh", "dense.mvs", "-m", "mesh.ply", "-o", "model.glb", "--export-type", "glb", "--resolution-level", {"low": 1, "medium": 0, "high": 0}[q],
         "--global-seam-leveling", 0, "--local-seam-leveling", 0, "--empty-color", 0x5F6652)  # this version's colour blending turns patches black
    if not os.path.exists("model.glb"): fail("The 3D model could not be finished.")
    pack_glb("model.glb", "out/odm_texturing/odm_textured_model_geo.glb"); off = np.array(where["off"]) if where else np.zeros(3); geo = (where["zone"], where["south"]) if where else None
    os.makedirs("out/odm_georeferencing", exist_ok=True); write_las("out/odm_georeferencing/odm_georeferenced_model.las", p + off, c, geo)
    if not where: return
    say(.93, "making the aerial map"); parts = read_glb("out/odm_texturing/odm_textured_model_geo.glb"); lo = np.percentile(p[:, :2], .5, 0) - 1; hi = np.percentile(p[:, :2], 99.5, 0) + 1
    size = max({"low": .10, "medium": .03, "high": .02}[q], float(np.sqrt(np.prod(hi - lo) / 1.5e8))); w, h = np.ceil((hi - lo) / size).astype(int); top, rgb = from_above(parts, size, lo[0], hi[1], w, h); known = np.isfinite(top)
    from PIL import Image
    os.makedirs("out/odm_orthophoto", exist_ok=True); pic = np.dstack([rgb, known.astype(np.uint8) * 255]); write_tif("out/odm_orthophoto/odm_orthophoto.tif", pic, size, lo[0] + off[0], hi[1] + off[1], geo)
    show = Image.fromarray(pic); show.thumbnail((8000, 8000)); show.save("out/odm_orthophoto/odm_orthophoto.png")
    say(.97, "making height maps"); os.makedirs("out/odm_dem", exist_ok=True); big = 2 if q == "low" else 2; size *= big; w, h = np.ceil((hi - lo) / size).astype(int); top, _ = from_above(parts, size, lo[0], hi[1], w, h); known = np.isfinite(top)
    write_tif("out/odm_dem/dsm.tif", np.where(known, top, -9999).astype(np.float32), size, lo[0] + off[0], hi[1] + off[1], geo)
    if q != "low": write_tif("out/odm_dem/dtm.tif", np.where(slide(known, 3, False), ground(top, known, size), -9999).astype(np.float32), size, lo[0] + off[0], hi[1] + off[1], geo)
