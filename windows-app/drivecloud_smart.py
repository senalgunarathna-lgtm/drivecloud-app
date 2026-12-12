"""Understands what is in each photo, on this PC, with the CLIP model (ViT-B/32).

CLIP turns a picture and a sentence into numbers that can be compared, which gives two things:
sorting photos into categories, and finding them by what they show ("dog", "beach at sunset").
Nothing leaves the PC. The model files live in the "models" folder next to this program:
  vision_model.onnx, text_model.onnx, vocab.json, merges.txt
"""

from __future__ import annotations

import hashlib
import io
import json
import os
import re
import sys
import threading
import time

MODEL_FILES = ("vision_model.onnx", "text_model.onnx", "vocab.json", "merges.txt")

# Several descriptions per category; a photo goes where its best description is closest.
PROMPTS = {
    "PEOPLE": ["a photo of a person", "a photo of a group of people", "a selfie", "a portrait of someone's face",
               "people sitting together at a picnic", "a photo of friends", "a person sleeping", "a crowd of people"],
    "PETS": ["a photo of a dog", "a photo of a cat", "a photo of a bird", "a photo of a pet animal",
             "a photo of a horse", "a photo of a fish in water", "a photo of wild animals"],
    "FOOD": ["a close-up photo of food on a plate", "a photo of a meal", "a photo of a drink", "a photo of a cake",
             "a photo of fruit and vegetables"],
    "NATURE": ["a landscape photo with no people", "a photo of mountains", "a photo of the sea and sky",
               "a photo of a sunset", "a photo of trees and plants", "a photo of a flower"],
    "VEHICLES": ["a photo of a car", "a photo of a motorcycle", "a photo of a bus or truck", "a photo of an airplane",
                 "a photo of a boat"],
    "SCREENSHOTS": ["a screenshot of a phone app", "a screenshot of a computer screen", "a screenshot of a chat",
                    "a screenshot of a website", "a screenshot of a video game menu", "a screenshot of a financial chart",
                    "a screenshot of a music player"],
    "DOCUMENTS": ["a photo of a paper document", "a scanned page of text", "a photo of a receipt",
                  "a photo of an identity card", "a photo of a form with writing", "a photo of an exam paper or handwritten notes"],
    "OTHER": ["a drawing or cartoon", "a meme with a caption", "a logo or icon", "a video game scene",
              "a photo of an object indoors", "a photo of a computer monitor on a desk", "a photo of a building", "a photo of a room", "a texture or pattern"],
}

PROMPTS_VERSION = hashlib.md5(json.dumps(PROMPTS, sort_keys=True).encode()).hexdigest()[:12]

# What a search is weighed against: a picture must fit the words clearly better than these
GENERIC = ["a photo", "a picture", "an image of something", "a random snapshot"]


class Tokenizer:
    """CLIP's own way of cutting text into pieces (byte-pair encoding)."""

    def __init__(self, folder: str):
        with open(os.path.join(folder, "vocab.json"), encoding="utf-8") as f:
            self.vocab = json.load(f)
        with open(os.path.join(folder, "merges.txt"), encoding="utf-8") as f:
            lines = f.read().split("\n")[1:]
        self.ranks = {tuple(line.split()): i for i, line in enumerate(lines) if len(line.split()) == 2}
        printable = list(range(33, 127)) + list(range(161, 173)) + list(range(174, 256))
        codes = list(printable)
        extra = 0
        for b in range(256):
            if b not in printable:
                printable.append(b)
                codes.append(256 + extra)
                extra += 1
        self.bytes = {b: chr(c) for b, c in zip(printable, codes)}

    def _pieces(self, token: str) -> list[str]:
        parts = list(token[:-1]) + [token[-1] + "</w>"]
        while len(parts) > 1:
            best = min(zip(parts, parts[1:]), key=lambda p: self.ranks.get(p, 10 ** 9))
            if best not in self.ranks:
                break
            merged, i = [], 0
            while i < len(parts):
                if i < len(parts) - 1 and (parts[i], parts[i + 1]) == best:
                    merged.append(parts[i] + parts[i + 1])
                    i += 2
                else:
                    merged.append(parts[i])
                    i += 1
            parts = merged
        return parts

    def encode(self, text: str) -> list[int]:
        ids = [49406]  # start
        for word in re.findall(r"'s|'t|'re|'ve|'m|'ll|'d|[^\W\d_]+|\d|[^\s\w]+", text.lower()):
            token = "".join(self.bytes[b] for b in word.encode("utf-8"))
            ids.extend(self.vocab[p] for p in self._pieces(token) if p in self.vocab)
        ids = ids[:76] + [49407]  # end
        return ids + [49407] * (77 - len(ids))


class Model:
    def __init__(self, folder: str):
        import numpy as np
        import onnxruntime as ort

        self.np = np
        options = ort.SessionOptions()
        # Leave some of the processor free for everything else on the PC
        options.intra_op_num_threads = max(1, (os.cpu_count() or 4) // 2)
        load = lambda name: ort.InferenceSession(os.path.join(folder, name), options, providers=["CPUExecutionProvider"])
        self.vision = load("vision_model.onnx")
        self.words = load("text_model.onnx")
        self.tokenizer = Tokenizer(folder)

    def _unit(self, v):
        return v / self.np.linalg.norm(v, axis=1, keepdims=True)

    def text(self, sentences: list[str]):
        ids = self.np.array([self.tokenizer.encode(s) for s in sentences], dtype=self.np.int64)
        return self._unit(self.words.run(None, {"input_ids": ids})[0])

    def prepare(self, picture):
        """A picture as the model expects it: its centre, 224 pixels square."""
        from PIL import Image

        np = self.np
        picture = picture.convert("RGB")
        scale = 224 / min(picture.size)
        picture = picture.resize((max(224, round(picture.width * scale)), max(224, round(picture.height * scale))),
                                 Image.BICUBIC)
        left, top = (picture.width - 224) // 2, (picture.height - 224) // 2
        pixels = np.asarray(picture.crop((left, top, left + 224, top + 224)), dtype=np.float32) / 255.0
        mean = np.array([0.48145466, 0.4578275, 0.40821073], dtype=np.float32)
        spread = np.array([0.26862954, 0.26130258, 0.27577711], dtype=np.float32)
        return ((pixels - mean) / spread).transpose(2, 0, 1)

    def images(self, prepared: list):
        return self._unit(self.vision.run(None, {"pixel_values": self.np.stack(prepared)})[0])


def find_models() -> str:
    """The models folder beside the script, or beside (or above) the built .exe."""
    here = os.path.dirname(os.path.abspath(sys.executable if getattr(sys, "frozen", False) else __file__))
    for folder in (os.path.join(here, "models"), os.path.join(os.path.dirname(here), "models")):
        if all(os.path.isfile(os.path.join(folder, f)) for f in MODEL_FILES):
            return folder
    return ""


class SmartIndex:
    """What has been learned about the photos on each shared drive, built in the background."""

    def __init__(self, data_dir: str, list_images, thumbnail, log=lambda m: None, models: str | None = None):
        self.dir = os.path.join(data_dir, "smart")
        self.list_images = list_images  # root -> {"images": [{"path", "size", "modified"}], "partial": bool}
        self.thumbnail = thumbnail  # full path -> JPEG bytes or None
        self.log = log
        self.models = find_models() if models is None else models
        self.lock = threading.RLock()
        self.loading = threading.Lock()
        self.model: Model | None = None
        self.prompt_vectors = None
        self.roots: dict[str, dict] = {}  # root -> state

    def available(self) -> bool:
        if not self.models:
            return False
        try:
            import numpy  # noqa: F401
            import onnxruntime  # noqa: F401
        except ImportError:
            return False
        return True

    def _load(self) -> Model:
        with self.loading:
            if self.model is None:
                model = Model(self.models)
                self.prompt_vectors = {name: model.text(prompts) for name, prompts in PROMPTS.items()}
                self.model = model
            return self.model

    # -- saved results
    def _file(self, root: str) -> str:
        return os.path.join(self.dir, re.sub(r"[^A-Za-z0-9]+", "_", root).strip("_") + ".npz")

    def _state(self, root: str) -> dict:
        with self.lock:
            state = self.roots.get(root)
            if state is None:
                state = {"items": {}, "done": 0, "total": 0, "running": False, "scanned": 0.0, "version": ""}
                try:
                    import numpy as np

                    with np.load(self._file(root), allow_pickle=False) as saved:
                        state["version"] = str(saved["version"])
                        for meta, vector, category in zip(saved["meta"], saved["vectors"], saved["categories"]):
                            path, size, modified = str(meta).rsplit("|", 2)
                            state["items"][path] = (int(size), int(modified), vector.astype(np.float32), str(category))
                except (OSError, ValueError, KeyError):
                    pass
                self.roots[root] = state
            return state

    def _save(self, root: str) -> None:
        import numpy as np

        with self.lock:
            items = list(self.roots[root]["items"].items())
            version = self.roots[root]["version"]
        if not items:
            return
        os.makedirs(self.dir, exist_ok=True)
        tmp = self._file(root) + ".tmp.npz"
        np.savez(tmp,
                 version=np.array(version),
                 meta=np.array([f"{p}|{s}|{m}" for p, (s, m, _, _) in items]),
                 vectors=np.stack([v for _, (_, _, v, _) in items]).astype(np.float16),
                 categories=np.array([c for _, (_, _, _, c) in items]))
        os.replace(tmp, self._file(root))

    # -- building
    def categorize(self, vector, name: str) -> str:
        if "screenshot" in name.lower():
            return "SCREENSHOTS"
        np = self.model.np
        best = np.array([float((self.prompt_vectors[c] @ vector).max()) for c in PROMPTS])
        chance = np.exp((best - best.max()) * 100)
        chance /= chance.sum()
        winner = int(chance.argmax())
        # A photo that fits nothing well is better left in "Other" than put somewhere wrong
        return list(PROMPTS)[winner] if chance[winner] >= 0.35 else "OTHER"

    def refresh(self, root: str, wait: bool = False) -> None:
        """Looks at photos not seen before. Runs in the background unless wait is set."""
        if not self.available():
            return
        state = self._state(root)
        with self.lock:
            if state["running"] or (not wait and time.time() - state["scanned"] < 60):
                return
            state["running"] = True
        if wait:
            self._build(root)
        else:
            threading.Thread(target=self._build, args=(root,), daemon=True).start()

    def _build(self, root: str) -> None:
        from PIL import Image

        state = self._state(root)
        try:
            listing = self.list_images(root)
            found = listing["images"]
            here = {f["path"]: (f["size"], int(f["modified"])) for f in found}
            with self.lock:
                gone = [] if listing["partial"] else [p for p in state["items"] if p not in here]
                for path in gone:
                    del state["items"][path]
                waiting = [p for p, meta in here.items()
                           if p not in state["items"] or state["items"][p][:2] != meta]
                state["total"], state["done"] = len(here), len(here) - len(waiting)
            stale = state["version"] != PROMPTS_VERSION
            if not waiting and not stale:
                return
            model = self._load()
            if stale:
                with self.lock:
                    for path, (size, modified, vector, _) in list(state["items"].items()):
                        category = self.categorize(vector, path.rsplit("/", 1)[-1])
                        state["items"][path] = (size, modified, vector, category)
                    state["version"] = PROMPTS_VERSION
            started, unsaved = time.time(), 0
            for start in range(0, len(waiting), 16):
                pictures, paths = [], []
                for path in waiting[start:start + 16]:
                    try:
                        data = self.thumbnail(os.path.join(root, *path.split("/")))
                        if data:
                            with Image.open(io.BytesIO(data)) as picture:
                                pictures.append(model.prepare(picture))
                            paths.append(path)
                    except (OSError, ValueError):
                        continue
                if pictures:
                    vectors = model.images(pictures)
                    with self.lock:
                        for path, vector in zip(paths, vectors):
                            size, modified = here[path]
                            category = self.categorize(vector, path.rsplit("/", 1)[-1])
                            state["items"][path] = (size, modified, vector, category)
                with self.lock:
                    state["done"] += len(waiting[start:start + 16])
                unsaved += len(pictures)
                if unsaved >= 200:
                    unsaved = 0
                    self._save(root)
            self._save(root)
            self.log(f"Sorted {len(waiting)} photos in {int(time.time() - started)} s")
        except Exception as e:  # a bad file or missing package must not stop the server
            self.log(f"Photo sorting stopped: {e}")
        finally:
            with self.lock:
                state["running"] = False
                state["scanned"] = time.time()

    # -- answers
    def status(self, root: str, prefix: str = "") -> dict:
        """Categories of the photos under root (only those inside the folder prefix, if given)."""
        state = self._state(root)
        inside = prefix + "/" if prefix else ""
        with self.lock:
            items = [{"path": p[len(inside):], "size": s, "modified": m, "category": c}
                     for p, (s, m, _, c) in state["items"].items() if p.startswith(inside)]
            reply = {"available": self.available(), "running": state["running"], "done": state["done"],
                     "total": state["total"], "items": items}
        items.sort(key=lambda i: i["modified"], reverse=True)
        return reply

    def search(self, root: str, words: str, prefix: str = "", limit: int = 300) -> list[tuple[str, float]]:
        """Photos that show what the words say, best first, as (path, closeness)."""
        if not words or not self.available():
            return []
        state = self._state(root)
        inside = prefix + "/" if prefix else ""
        with self.lock:
            items = [(p, v) for p, (_, _, v, _) in state["items"].items() if p.startswith(inside)]
        if not items:
            return []
        model = self._load()
        np = model.np
        queries = model.text([f"a photo of a {words}", f"a photo of {words}", words] + GENERIC)
        matrix = np.stack([v for _, v in items])
        scores = matrix @ queries.T
        wanted = scores[:, :3].max(axis=1)
        other = scores[:, 3:]
        # How much more the picture is "the words" than it is just "a photo"
        chance = 1 / (1 + np.exp(-100 * (wanted[:, None] - other)).sum(axis=1))
        keep = (chance >= 0.55) & (wanted >= 0.215)
        if keep.any():
            # Nothing far weaker than the best match
            keep &= wanted >= wanted[keep].max() - 0.06
        order = [i for i in np.argsort(-wanted) if keep[i]][:limit]
        return [(items[i][0][len(inside):], float(wanted[i])) for i in order]
