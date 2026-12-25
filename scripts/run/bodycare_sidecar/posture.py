"""Local chair context and visible leg evidence for the Body Care mirror."""
import math
import time
from pathlib import Path

import numpy as np


def visible(p):
    return p.visibility >= 0.6 and 0 <= p.x <= 1 and 0 <= p.y <= 1


def leg_pose(pose, world):
    votes = []
    if not pose or not world:
        return "unknown"
    for side in (0, 1):
        ids = [i + side for i in (23, 25, 27)]
        if not all(visible(pose[i]) for i in ids):
            continue
        hip, knee, ankle = [np.array([world[i].x, world[i].y, world[i].z]) for i in ids]
        a, b = hip - knee, ankle - knee
        length = np.linalg.norm(a)
        denom = length * np.linalg.norm(b)
        if denom < 1e-5:
            continue
        angle = math.degrees(math.acos(np.clip(np.dot(a, b) / denom, -1, 1)))
        if angle > 155 and -a[1] > length * .75 and b[1] > 0:
            votes.append("stand")
        elif 60 < angle < 125 and abs(a[1]) < length * .55 and b[1] > 0:
            votes.append("sit")
    return votes[0] if votes and len(set(votes)) == 1 else "unknown"


def aligned(box, pose, aspect=1.0):
    if not pose or not all(visible(pose[i]) for i in (11, 12)):
        return False
    left, top, right, bottom = box
    shoulders = [pose[11], pose[12]]
    x, y = (sum(getattr(p, axis) for p in shoulders)/2 for axis in ("x", "y"))
    span = math.hypot((shoulders[0].x-shoulders[1].x)*aspect, shoulders[0].y-shoulders[1].y)
    width = (right-left)*aspect
    if width < max(.08, span*.55) or bottom-top < .12:
        return False
    if all(visible(pose[i]) for i in (23, 24)):
        hx = (pose[23].x + pose[24].x)/2
        hy = (pose[23].y + pose[24].y)/2
        tilt = math.degrees(math.atan2(abs(hx-x)*aspect, hy-y))
        return tilt <= 45 and abs(hx-(left+right)/2) <= .42*(right-left) and top <= hy <= bottom
    # Hips occluded: compare shoulder centre to the lower chair region.
    dx = abs(x-(left+right)/2)*aspect
    dy = bottom-y
    return (dx <= .38*width and dy > max(.1, .32*span)
            and top <= y + .6*span and math.atan2(dx,dy) < math.radians(32))


DESK_OBJECTS = {
    "bottle":"Bottle", "cell phone":"Phone", "cup":"Cup", "book":"Book",
    "keyboard":"Keyboard", "mouse":"Mouse", "remote":"Remote", "scissors":"Scissors",
    "backpack":"Backpack", "dining table":"Table", "tv":"Screen", "laptop":"Laptop",
    "bowl":"Bowl", "clock":"Clock", "potted plant":"Plant",
}


class ChairContext:
    def __init__(self, mp):
        self.mp = mp
        self.detector = None
        self.next_check = 0
        self.boxes = []
        self.previous_boxes = []
        self.drink_boxes = []
        self.objects = set()
        self.model_name = "efficientdet_lite0.tflite"
        self.tile = 0
        self.next_tile = 0
        self.small_seen = {}
        self.detail = None
        self.next_detail = 0
        self.detail_turn = 0
        self.gesture_model = None
        self.next_hand = 0
        self.gestures = []
        self.hand_failed = False
        try:
            rfdetr = Path(__file__).with_name("rfdetr_nano_gpu_384_q100_fp16.tflite")
            model = rfdetr if rfdetr.is_file() else Path(__file__).with_name("efficientdet_lite0.tflite")
            self.model_name = model.name
            vision = mp.tasks.vision
            self.detector = vision.ObjectDetector.create_from_options(
                vision.ObjectDetectorOptions(
                    base_options=mp.tasks.BaseOptions(model_asset_path=str(model)),
                    category_allowlist=["chair", *DESK_OBJECTS],
                    score_threshold=.25, max_results=24))
        except Exception as exc:
            print(f"Chair detection unavailable: {exc}", flush=True)

    def hands(self, rgb):
        now = time.monotonic()
        if self.hand_failed:
            return None
        if now < self.next_hand:
            return self.gestures
        self.next_hand = now + .25
        try:
            if self.gesture_model is None:
                vision = self.mp.tasks.vision
                path = Path(__file__).with_name("gesture_recognizer.task")
                self.gesture_model = vision.GestureRecognizer.create_from_options(
                    vision.GestureRecognizerOptions(num_hands=2,
                        base_options=self.mp.tasks.BaseOptions(model_asset_buffer=path.read_bytes())))
            result = self.gesture_model.recognize(
                self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=rgb))
            self.gestures = sorted({hand[0].category_name.replace("_"," ").title()
                for hand in result.gestures if hand and hand[0].score >= .65
                and hand[0].category_name not in ("None", "", None)})
            return self.gestures
        except Exception as exc:
            self.hand_failed = True
            print(f"Gesture detection unavailable: {exc}", flush=True)
            return None

    def _detail_scan(self, rgb, pose, now):
        if now < self.next_detail:
            return
        self.next_detail = now + .38
        try:
            if self.detail is None:
                vision = self.mp.tasks.vision
                path = Path(__file__).with_name("efficientdet_lite2.tflite")
                self.detail = vision.ObjectDetector.create_from_options(
                    vision.ObjectDetectorOptions(
                        base_options=self.mp.tasks.BaseOptions(model_asset_buffer=path.read_bytes()),
                        category_allowlist=["cell phone","bottle"], score_threshold=.36, max_results=4))
            h,w = rgb.shape[:2]
            turn = self.detail_turn
            self.detail_turn = (turn+1)%3
            if turn:
                wrist = pose[14+turn] if pose else None
                x,y = (wrist.x,wrist.y-.08) if wrist and visible(wrist) else (.5,.33*turn)
                size = int(min(h,w)*.68)
                left = max(0,min(w-size,int(x*w)-size//2))
                top = max(0,min(h-size,int(y*h)-size//2))
                rgb = np.ascontiguousarray(rgb[top:top+size,left:left+size])
            result = self.detail.detect(self.mp.Image(image_format=self.mp.ImageFormat.SRGB,data=rgb))
            for item in result.detections:
                self.small_seen[DESK_OBJECTS[item.categories[0].category_name]] = now
        except Exception as exc:
            self.next_detail = float("inf")
            print(f"Secondary object detector unavailable: {exc}", flush=True)

    def preview_objects(self, rgb, pose=None):
        """Stagger overlapping close-ups for small objects while the mirror is open."""
        if not self.detector:
            return None
        now = time.monotonic()
        self._detail_scan(rgb, pose, now)
        if now >= self.next_tile:
            self.next_tile = now + .24
            h, w = rgb.shape[:2]
            th, tw = int(h*.62), int(w*.62)
            x = (self.tile % 2)*(w-tw)
            y = (self.tile // 2)*(h-th)
            self.tile = (self.tile+1) % 4
            crop = np.ascontiguousarray(rgb[y:y+th, x:x+tw])
            try:
                result = self.detector.detect(self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=crop))
                for item in result.detections:
                    cat = item.categories[0]
                    if cat.category_name in ("bottle","cell phone","cup","mouse","remote","book") and cat.score >= .35:
                        self.small_seen[DESK_OBJECTS[cat.category_name]] = now
            except Exception as exc:
                self.next_tile = now + 30
                print(f"Detail scan paused: {exc}", flush=True)
        recent = {name for name,t in self.small_seen.items() if now-t < 1.3}
        return sorted(self.objects | recent)

    def check(self, rgb, pose):
        if not self.detector:
            self.boxes = []
            return False
        now = time.monotonic()
        if now >= self.next_check:
            self.next_check = now + .8
            h, w = rgb.shape[:2]
            self.previous_boxes = self.boxes
            self.boxes = []
            self.drink_boxes = []
            self.objects.clear()
            try:
                result = self.detector.detect(self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=rgb))
                for item in result.detections:
                    category = item.categories[0]
                    name = category.category_name
                    b = item.bounding_box
                    norm_box = (b.origin_x/w, b.origin_y/h,
                                (b.origin_x+b.width)/w, (b.origin_y+b.height)/h)
                    if name != "chair":
                        if name in DESK_OBJECTS and category.score >= (.35 if name in ("cell phone","bottle") else .40):
                            self.objects.add(DESK_OBJECTS[name])
                            if name in ("bottle", "cup"):
                                self.drink_boxes.append(norm_box)
                        continue
                    self.boxes.append(norm_box)
            except Exception as exc:
                print(f"Chair detection stopped: {exc}", flush=True)
                self.close()
        aspect = rgb.shape[1]/rgb.shape[0]
        return all(any(aligned(box, pose, aspect) for box in boxes)
                   for boxes in (self.boxes, self.previous_boxes))

    def close(self):
        if self.detail:
            self.detail.close()
            self.detail = None
        if self.gesture_model:
            self.gesture_model.close()
            self.gesture_model = None
        if self.detector:
            self.detector.close()
            self.detector = None


class PostureEvidence:
    def __init__(self):
        self.previous = None
        self.since = 0
        self.last = 0
        self.anchor = None
        self.opposite_since = None

    def resolve(self, hint, legs, chair, score, now, pose=None):
        shoulders = None
        if pose and visible(pose[11]) and visible(pose[12]):
            l,r = pose[11],pose[12]
            # Side views foreshorten the horizontal span. Include pose depth.
            shoulders = ((l.x+r.x)/2, (l.y+r.y)/2, math.hypot(l.x-r.x,l.z-r.z))
        if not shoulders or now-self.last > .75 or legs == "sit":
            self.anchor = None
        if self.anchor:
            start, x, y, width = self.anchor
            sx,sy,span = shoulders
            if (now-start > 15 or abs(sy-y) > .075 or abs(sx-x) > .24
                    or not .48*width <= span <= 1.85*width):
                self.anchor = None
        if hint != "sit" or not self.anchor:
            self.opposite_since = None
        elif self.opposite_since is None:
            self.opposite_since = now
        if self.anchor and self.opposite_since is not None and now-self.opposite_since >= .45:
            self.anchor = None
        if self.anchor and legs == "unknown" and hint != "stand" and not chair:
            self.last = now
            return "stand", "Standing estimate - shoulder continuity"
        # A chair alone is never a timed observation.
        if legs != "unknown":
            if hint not in ("unknown", legs):
                hint, reason = "unknown", "Conflicting cues"
            else:
                hint, reason = legs, "Visible legs"
        elif hint != "unknown":
            reason = "Calibrated upper body"
            if hint == "stand" and chair and score is not None and score < .65:
                hint, reason = "unknown", "Conflicting cues"
        else:
            reason = "Uncertain"
        if hint != self.previous or now - self.last > .75:
            self.since = now
        self.previous, self.last = hint, now
        if hint != "unknown" and now - self.since < .65:
            return "unknown", "Checking pose"
        if hint == "stand" and shoulders and shoulders[2] > .09:
            self.anchor = (now,*shoulders)
        elif hint == "sit" or reason == "Conflicting cues":
            self.anchor = None
        return hint, reason


class HydrationCue:
    """Opt-in debounced water-drinking cue from bottle/cup + mouth/wrist overlap.

    Emits True at most once per cooldown_s (default 60s) after continuous dwell_s
    (default 1.5s) of a detected bottle/cup near the mouth with a raised wrist.
    Strictly body-care telemetry only — never couples to SoftLand/Arm.
    """

    def __init__(self, dwell_s: float = 1.5, cooldown_s: float = 60.0):
        self.dwell_s = dwell_s
        self.cooldown_s = cooldown_s
        self._sip_since: float | None = None
        self._last_event: float = -1e9

    def update(self, drink_boxes, pose, now: float) -> bool:
        if (now - self._last_event) < self.cooldown_s:
            self._sip_since = None
            return False
        if not drink_boxes or not pose or len(pose) < 17:
            self._sip_since = None
            return False
        mouth_pts = [pose[i] for i in (0, 9, 10) if i < len(pose) and visible(pose[i])]
        wrists = [pose[i] for i in (15, 16) if i < len(pose) and visible(pose[i])]
        if not mouth_pts:
            self._sip_since = None
            return False
        mx = sum(p.x for p in mouth_pts) / len(mouth_pts)
        my = sum(p.y for p in mouth_pts) / len(mouth_pts)
        near_mouth = False
        for left, top, right, bottom in drink_boxes:
            pad = 0.08
            if (left - pad) <= mx <= (right + pad) and (top - pad) <= my <= (bottom + pad):
                # Require either a wrist near mouth or tight direct overlap
                if not wrists or any(math.hypot(w.x - mx, w.y - my) <= 0.28 for w in wrists):
                    near_mouth = True
                    break
        if not near_mouth:
            self._sip_since = None
            return False
        if self._sip_since is None:
            self._sip_since = now
            return False
        if (now - self._sip_since) >= self.dwell_s and (now - self._last_event) >= self.cooldown_s:
            self._last_event = now
            self._sip_since = None
            return True
        return False
