"""Makes an aerial map without a 3D model: heights from the measured points, and colour straight from the photos."""
import os, threading
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from engine import say, fail, write_las, write_tif
from surface import slide, fill, ground

SOFT = .015   # how gently one photo gives way to the next
STEEP = 3.0   # photos that see a place from more than 60 degrees off straight down are not used there
HIDDEN = .4   # a photo whose view is blocked is used only where no other can see
BLOCK = 256


def heights(p, lo, hi):
    """A grid of the highest ground, roof or treetop in each square, and which squares were measured."""
    ok = np.all((p[:, :2] >= lo) & (p[:, :2] < hi), 1); q = p[ok]; xy = q[:, :2] - lo
    used = len(np.unique((xy[:, 0] // 1).astype(np.int64) << 32 | (xy[:, 1] // 1).astype(np.int64)))
    size = float(np.clip(1.5 * np.sqrt(used / len(q)), .05, 1)); size = max(size, float(np.sqrt(np.prod(hi - lo) / 3e7))); w, h = np.ceil((hi - lo) / size).astype(int)
    i = np.minimum(((hi[1] - q[:, 1]) / size).astype(np.int64), h - 1) * w + np.minimum((xy[:, 0] / size).astype(np.int64), w - 1)
    o = np.lexsort((q[:, 2], i)); i = i[o]; z = q[o, 2]; first = np.flatnonzero(np.r_[True, i[1:] != i[:-1]]); n = np.diff(np.r_[first, len(i)])
    top = np.zeros(w * h, np.float32); known = np.zeros(w * h, bool); top[i[first]] = z[first + (n * 3) // 4]; known[i[first]] = True  # not the very top, which may be a stray point
    top = top.reshape(h, w); known = known.reshape(h, w); full = fill(top, known); e = np.pad(full, 1, mode="edge")
    return np.median(np.stack([e[y:y + h, x:x + w] for y in range(3) for x in range(3)]), 0).astype(np.float32) if w * h < 4e6 else calm(e, h, w), known, size


def calm(e, h, w):
    """The same middle-of-nine smoothing, a strip at a time to save memory."""
    out = np.empty((h, w), np.float32)
    for a in range(0, h, 256): b = min(h, a + 256); out[a:b] = np.median(np.stack([e[y + a:y + b, x:x + w] for y in range(3) for x in range(3)]), 0)
    return out


def rounded(a, r):
    """Rounds off a shape's corners and steps, by keeping what is mostly surrounded by it."""
    b = a.astype(np.float32)
    for _ in range(2):
        for axis in (0, 1): c = np.cumsum(np.pad(b, [(r + 1, r) if k == axis else (0, 0) for k in (0, 1)], mode="edge"), axis, dtype=np.float64); n = c.shape[axis]; b = ((c.take(range(2 * r + 1, n), axis) - c.take(range(0, n - 2 * r - 1), axis)) / (2 * r + 1)).astype(np.float32)
    return b > .5


class Photos:
    def __init__(self, folder, keep):
        import pycolmap as cm
        r = cm.Reconstruction(os.path.join(folder, "sparse")); self.folder = os.path.join(folder, "images"); self.keep = keep; self.open = OrderedDict(); self.lock = threading.Lock(); self.names = []; R = []; T = []; K = []; S = []
        for i in sorted(r.images.values(), key=lambda i: i.name):
            if not i.has_pose: continue
            c = r.cameras[i.camera_id]; m = (i.cam_from_world() if callable(i.cam_from_world) else i.cam_from_world).matrix(); self.names.append(i.name); R.append(m[:, :3]); T.append(m[:, 3]); K.append([c.focal_length_x, c.focal_length_y, c.principal_point_x, c.principal_point_y]); S.append([c.width, c.height])
        self.R, self.T, self.K, self.S = map(np.array, (R, T, K, S)); self.at = -np.einsum("nji,nj->ni", self.R, self.T); self.gain = np.ones((len(R), 3), np.float32)

    def __len__(self): return len(self.names)

    def picture(self, i):
        with self.lock:
            if i in self.open: self.open.move_to_end(i); return self.open[i]
        from PIL import Image
        with Image.open(os.path.join(self.folder, self.names[i])) as f: a = np.asarray(f.convert("RGB"))
        with self.lock:
            self.open[i] = a
            while len(self.open) > self.keep: self.open.popitem(last=False)
        return a

    def look(self, i, x, y, z):
        """Where places are in photo i, and how far from straight down it sees them. That is infinite where it does not. Last, how far inside its view they are, below 0 outside."""
        c = self.at[i]; dx, dy, dz = x - c[0], y - c[1], c[2] - z; R, T, (fx, fy, cx, cy), (w, h) = self.R[i], self.T[i], self.K[i], self.S[i]
        X, Y, Z = (R[k, 0] * x + R[k, 1] * y + R[k, 2] * z + T[k] for k in range(3)); front = Z > .5; Z = np.where(front, Z, 1); u = fx * X / Z + cx; v = fy * Y / Z + cy
        edge = np.minimum(np.minimum(u, w - u) / w, np.minimum(v, h - v) / h); ok = front & (edge > .002) & (dz > 1); steep = (dx * dx + dy * dy) / np.where(dz > 1, dz, 1) ** 2
        return u, v, np.where(ok & (steep < STEEP), steep + .05 * np.clip(1 - edge / .04, 0, 1), np.inf), np.where(front & (dz > 1), np.clip(np.minimum(edge - .002, (STEEP - steep) * .1), -1, 1), -1)


def build(where, p, c):
    from PIL import Image
    off = np.array(where["off"]); geo = (where["zone"], where["south"]); pics = Photos("dense", 24)
    os.makedirs("out/odm_georeferencing", exist_ok=True); write_las("out/odm_georeferencing/odm_georeferenced_model.las", p + off, c, geo)
    say(.86, "measuring heights"); lo = np.percentile(p[:, :2], .5, 0) - 1; hi = np.percentile(p[:, :2], 99.5, 0) + 1; top, known, g = heights(p, lo, hi); H, W = top.shape
    # Gaps such as water and snow are filled in, but the map does not grow outwards.
    r = int(np.ceil(30 / g)); inside = slide(slide(np.pad(known, r), r, False), r, True)[r:-r, r:-r]
    inside = rounded(inside, max(1, int(3 / g)))
    def at(x, y): return np.clip(((hi[1] - y) / g).astype(np.int64), 0, H - 1), np.clip(((x - lo[0]) / g).astype(np.int64), 0, W - 1)
    def smooth(x, y):
        """Heights between the grid's points, so straight lines stay straight."""
        fx = np.clip((x - lo[0]) / g - .5, 0, W - 1.001); fy = np.clip((hi[1] - y) / g - .5, 0, H - 1.001); ix = fx.astype(np.int64); iy = fy.astype(np.int64); fx -= ix; fy -= iy
        return (top[iy, ix] * (1 - fx) + top[iy, ix + 1] * fx) * (1 - fy) + (top[iy + 1, ix] * (1 - fx) + top[iy + 1, ix + 1] * fx) * fy
    # As sharp as the photos themselves, unless the map would be too large to open.
    mid = float(np.median(top[known])); native = float(np.median(np.maximum(pics.at[:, 2] - mid, 2) / pics.K[:, 0])); size = max(native, float(np.sqrt(np.prod(hi - lo) / 1.5e8))); w, h = np.ceil((hi - lo) / size).astype(int)
    print(f"{len(pics)} photos, heights every {g:.2f} m, map {w} x {h} at {size * 100:.1f} cm", flush=True)

    say(.88, "choosing the best photo for each place"); s = 32; gx = lo[0] + (np.arange(0, w + s, s) + .5) * size; gy = hi[1] - (np.arange(0, h + s, s) + .5) * size; X, Y = np.meshgrid(gx, gy); Zs = top[at(X, Y)]
    seen = np.full((len(pics), *X.shape), np.inf, np.float16)
    first = np.full(X.shape, -1.0); second = first.copy()
    for i in range(len(pics)): seen[i], m = pics.look(i, X, Y, Zs)[2:]; second = np.maximum(second, np.minimum(first, m)); first = np.maximum(first, m)
    # The edge follows where photos overlap, because one alone gives no heights.
    fy = np.clip((np.arange(H) + .5) * g / size / s, 0, X.shape[0] - 1.001); fx = np.clip((np.arange(W) + .5) * g / size / s, 0, X.shape[1] - 1.001); iy = fy.astype(int); ix = fx.astype(int); fy = (fy - iy)[:, None]; fx = fx - ix
    inside &= (second[iy][:, ix] * (1 - fx) + second[iy][:, ix + 1] * fx) * (1 - fy) + (second[iy + 1][:, ix] * (1 - fx) + second[iy + 1][:, ix + 1] * fx) * fy > 0
    best = seen.min(0); near = seen <= best + .15; near &= np.isfinite(seen)
    if not np.isfinite(best).any(): fail("The photos do not look down on the ground, so they cannot be made into a map.")
    match(pics, X, Y, Zs, seen)

    say(.91, "drawing the map"); pic = np.zeros((h, w, 4), np.uint8); n = BLOCK // s; jobs = []
    for by in range(0, h, BLOCK):
        row = [(by, bx) for bx in range(0, w, BLOCK)]; jobs += row if (by // BLOCK) % 2 == 0 else row[::-1]
    done = [0]
    def draw(job):
        by, bx = job; done[0] += 1
        if done[0] % 50 == 0: say(.91 + .06 * done[0] / len(jobs), "drawing the map")
        J, I = by // s, bx // s; use = np.flatnonzero(near[:, J:J + n + 1, I:I + n + 1].any((1, 2)))
        if not len(use): return
        a, b = min(BLOCK, h - by), min(BLOCK, w - bx); x, y = np.meshgrid(lo[0] + (np.arange(bx, bx + b) + .5) * size, hi[1] - (np.arange(by, by + a) + .5) * size); keep = inside[at(x, y)]
        if not keep.any(): return
        z = smooth(x, y); T = []; UV = []; q = (slice(None, None, 4),) * 2
        for i in use:
            u, v, t, _ = pics.look(i, x, y, z)
            if len(use) > 1: t = t + HIDDEN * np.repeat(np.repeat(blocked(pics.at[i], x[q], y[q], z[q]), 4, 0), 4, 1)[:a, :b]
            T.append(t); UV.append((u, v))
        T = np.stack(T); low = T.min(0); keep &= np.isfinite(low); K = np.exp(-(T - np.where(np.isfinite(low), low, 0)) / SOFT); rgb = np.zeros((a, b, 3), np.float32); total = np.zeros((a, b), np.float32)
        for i, k, (u, v) in zip(use, K, UV):
            m = (k > .003) & keep
            if m.any(): f = k[m].astype(np.float32); rgb[m] += pick(pics.picture(i), u[m], v[m]) * pics.gain[i] * f[:, None]; total[m] += f
        keep &= total > 0; rgb = np.clip(rgb / np.where(keep, total, 1)[..., None] + .5, 0, 255); out = pic[by:by + a, bx:bx + b]; out[..., :3] = np.where(keep[..., None], rgb, 0); out[..., 3] = keep * 255
    def blocked(c, x, y, z):
        """True where something tall stands between a place and the camera."""
        hid = np.zeros(x.shape, bool)
        for up in (1, 2, 4, 7, 11, 16, 24): f = up / np.maximum(c[2] - z, up + 1); hid |= top[at(x + f * (c[0] - x), y + f * (c[1] - y))] > z + up + .5
        return hid
    with ThreadPoolExecutor(min(8, max(1, (os.cpu_count() or 2) - 1))) as t: list(t.map(draw, jobs))
    say(.97, "saving the map"); os.makedirs("out/odm_orthophoto", exist_ok=True); write_tif("out/odm_orthophoto/odm_orthophoto.tif", pic, size, lo[0] + off[0], hi[1] + off[1], geo)
    show = Image.fromarray(pic); show.thumbnail((8000, 8000)); show.save("out/odm_orthophoto/odm_orthophoto.png")
    say(.98, "making height maps"); os.makedirs("out/odm_dem", exist_ok=True)
    write_tif("out/odm_dem/dsm.tif", np.where(inside, top, -9999).astype(np.float32), g, lo[0] + off[0], hi[1] + off[1], geo)
    write_tif("out/odm_dem/dtm.tif", np.where(inside, ground(top, known, g), -9999).astype(np.float32), g, lo[0] + off[0], hi[1] + off[1], geo)


def pick(a, u, v):
    """Colours between the pixels of a photo."""
    h, w = a.shape[:2]; u = np.clip(u - .5, 0, w - 1.001); v = np.clip(v - .5, 0, h - 1.001); x = u.astype(np.int64); y = v.astype(np.int64); f = (u - x).astype(np.float32)[:, None]; e = (v - y).astype(np.float32)[:, None]; b = a.reshape(-1, 3); i = y * w + x
    return (b[i] * (1 - f) + b[i + 1] * f) * (1 - e) + (b[i + w] * (1 - f) + b[i + w + 1] * f) * e


def match(pics, X, Y, Z, seen):
    """Evens out brightness and tint between photos, from the places that several of them show."""
    from PIL import Image
    n = len(pics); spots = np.flatnonzero(np.isfinite(seen).sum(0).ravel() > 1); spots = spots[:: max(1, len(spots) // 20000)]
    if n < 2 or not len(spots): return
    x, y, z = X.ravel()[spots], Y.ravel()[spots], Z.ravel()[spots]; L = np.zeros((n, len(spots), 3), np.float32); M = np.zeros((n, len(spots)), bool)
    def one(i):
        u, v, t, _ = pics.look(i, x, y, z); m = t < 1.2
        if not m.any(): return
        with Image.open(os.path.join(pics.folder, pics.names[i])) as f: f.draft("RGB", (f.width // 8, f.height // 8)); a = np.asarray(f.convert("RGB").resize((pics.S[i][0] // 32, pics.S[i][1] // 32), Image.BOX), np.float32)
        c = a[np.clip((v[m] / 32).astype(int), 0, a.shape[0] - 1), np.clip((u[m] / 32).astype(int), 0, a.shape[1] - 1)]; good = (c.min(1) > 8) & (c.max(1) < 247); k = np.flatnonzero(m)[good]; L[i, k] = np.log(c[good]); M[i, k] = True
    with ThreadPoolExecutor(min(8, max(1, (os.cpu_count() or 2) - 1))) as t: list(t.map(one, range(n)))
    g = np.zeros((n, 3), np.float32); w = M[..., None].astype(np.float32); many = w.sum(0); some = w.sum(1)
    for _ in range(40):
        mean = ((L + g[:, None]) * w).sum(0) / np.maximum(many, 1); g = ((mean - L) * w).sum(1) / (some + .5 * some.mean() + 1)  # the pull towards no change stops it drifting lighter or darker across the map
    pics.gain = np.exp(np.clip(g, -.3, .3)); print(f"brightness evened out by up to {float(np.abs(g).max()) * 100:.0f}%", flush=True)
