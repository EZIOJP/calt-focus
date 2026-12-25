"""Session-only, PC-side lower-body appearance matching for a fixed phone."""
import hashlib
import secrets
import socket
import ssl
import threading
import time
from pathlib import Path

import cv2
import numpy as np


def pairing_url(token):
    cert = Path(__file__).resolve().parents[3]/"data/productivity/behavior/hub_tls/hub.crt"
    der = ssl.PEM_cert_to_DER_cert(cert.read_text())
    fingerprint = hashlib.sha256(der).hexdigest()
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.connect(("192.0.2.1", 9))
        host = sock.getsockname()[0]
    return f"caltlegs://{host}:8768/{token}/{fingerprint}"


def feature(image):
    # Local contrast and coarse edges. Discard the original luminance frame.
    small = cv2.resize(image, (48,36), interpolation=cv2.INTER_AREA).astype(np.float32)
    if small.std() < 6:
        return None
    small = (small-small.mean()) / small.std()
    result = np.concatenate([small.ravel(), np.diff(small,axis=0).ravel(),
                             np.diff(small,axis=1).ravel()])
    return result / np.linalg.norm(result)


class PhoneLegs:
    def __init__(self):
        self.lock = threading.Lock()
        self.reset()

    def reset(self):
        self.token = ""
        self.expires = 0
        self.last = 0
        self.refs = {}
        self.mode = ""
        self.buffer = []
        self.hint = self.candidate = "unknown"
        self.streak = 0
        self.note = "Disconnected"

    def command(self, action):
        with self.lock:
            if action == "disconnect":
                self.reset()
            elif action == "pair":
                self.reset()
                token = secrets.token_urlsafe(24)
                url = pairing_url(token)
                self.token = token
                self.expires = time.monotonic()+120
                self.note = "Scan within two minutes"
                return {"qr": url}
            elif action in ("sit","stand") and self.last and time.monotonic()-self.last < 1.5:
                self.mode = action
                self.buffer = []
                self.streak = 0
                self.hint = "unknown"
                self.note = "Hold still for two seconds"
                self.start = time.monotonic()
            else:
                raise ValueError("Connect the phone first")
            return {}

    def status(self):
        with self.lock:
            now = time.monotonic()
            if self.token and now > self.expires:
                self.reset()
            live = bool(self.last and now-self.last < 1.5)
            return dict(live=live, hint=self.hint if live else "unknown",
                        saved=sorted(self.refs), mode=self.mode if live else "",
                        note="Signal lost" if self.last and not live else self.note)

    def accept(self, token, image):
        with self.lock:
            now = time.monotonic()
            if not self.token or now > self.expires or not secrets.compare_digest(token,self.token):
                return False
            if image is None:
                self.reset()
                return True
            if now-self.last > 1.5:
                self.hint = "unknown"
                self.streak = 0
                self.mode = ""
                self.note = "Capture both poses"
            self.last = now
            self.expires = now+20
            x = feature(image)
            if self.mode:
                if x is not None:
                    self.buffer.append(x)
                if now-self.start >= 2:
                    self.finish()
                return True
            vote = "unknown"
            if x is None:
                self.note = "Too dark or blocked"
            elif len(self.refs) == 2:
                scores = sorted((float(x @ v), k) for k,v in self.refs.items())
                if scores[1][0] >= .68 and scores[1][0]-scores[0][0] >= .10:
                    vote = scores[1][1]
                self.note = "Comparing poses" if vote != "unknown" else "Uncertain · check framing"
            self.streak = self.streak+1 if self.candidate == vote else 1
            self.candidate = vote
            self.hint = vote if self.streak >= 3 else "unknown"
            return True

    def finish(self):
        mode = self.mode
        self.mode = ""
        frames, self.buffer = self.buffer, []
        if len(frames) < 4:
            self.note = "Too few clear frames · retry"
            return
        avg = np.mean(frames,axis=0)
        if np.linalg.norm(avg) < .89:
            self.note = "Movement during capture · retry"
            return
        avg /= np.linalg.norm(avg)
        other = self.refs.get("sit" if mode=="stand" else "stand")
        if other is not None and avg @ other > .85:
            self.note = "Poses too similar · reframe legs and retry"
            return
        self.refs[mode] = avg
        self.note = "Saved " + mode


def fuse(sample, preview, phone):
    # Never add two durations. The writer receives one decision per interval.
    if not phone["live"]:
        return
    if phone["mode"]:
        sample["calibrating"] = "phone-" + phone["mode"]
        sample["sit_stand_hint"] = "unknown"
        reason = "Calibrating phone"
    elif phone["hint"] != "unknown" and sample.get("present"):
        upper = sample["sit_stand_hint"]
        if upper not in ("unknown",phone["hint"]):
            sample["sit_stand_hint"] = "unknown"
            reason = "Camera disagreement"
        else:
            sample["sit_stand_hint"] = phone["hint"]
            reason = "Phone legs + laptop presence" if upper=="unknown" else "Both cameras agree"
    else:
        return
    sample["sit_stand_score"] = None
    if preview is not None:
        preview.update(hint=sample["sit_stand_hint"],reason=reason)
