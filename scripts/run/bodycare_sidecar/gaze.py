"""Iris offsets in the rotating eye coordinate system. No frame persistence."""
import math
import numpy as np


def eye_offset(iris, corners):
    a,b = corners[0][:2], corners[3][:2]
    x,y = b-a
    span = math.hypot(x,y)
    if span < 9:
        return None
    u,v = iris[:2]-(a+b)/2
    dx,dy = (u*x+v*y)/span**2, (v*x-u*y)/span**2
    if abs(dx) > .45 or abs(dy) > .32:
        return None
    return float(dx),float(dy),span


def measure(eyes, data, calibrate=False):
    errors, weights = [], []
    for i, eye in enumerate(eyes):
        if eye is None:
            continue
        x,y,width = eye
        key = f"iris_{i}"
        if calibrate:
            n = data.get(key+"_n",0)+1
            data[key+"_n"] = n
            for axis,value in (("x",x),("y",y)):
                field = key+axis
                previous = data.get(field,0)
                data[field] = previous+(value-previous)/n
                data[field+"_m2"] = data.get(field+"_m2",0)+(value-previous)*(value-data[field])
        if data.get(key+"_n",0) >= 15:
            errors.append(math.hypot(x-data[key+"x"], y-data[key+"y"]))
            weights.append(width**2)
    if not errors:
        return None
    return round(max(0., 1.-float(np.average(errors,weights=weights))/.35),3)


def stable(data):
    for i in range(2):
        k = f"iris_{i}"
        n = data.get(k+"_n",0)
        if n >= 15 and (data.get(k+"x_m2",0)+data.get(k+"y_m2",0))/n <= .08**2:
            return True
    return False

def screens():
    """Ordered Windows desktop rectangles. Only dimensions leave the sidecar."""
    import ctypes as c
    from ctypes import wintypes as w
    found = []
    try:
        callback = c.WINFUNCTYPE(w.BOOL, w.HANDLE, w.HDC, c.POINTER(w.RECT), w.LPARAM)
        @callback
        def record(handle, dc, rect, data):
            r = rect.contents
            found.append((r.left,r.top,r.right-r.left,r.bottom-r.top))
            return True
        c.windll.user32.EnumDisplayMonitors(None,None,record,0)
    except (AttributeError, OSError):
        return []
    return [[width,height] for _,_,width,height in sorted(found)]


def match(eyes, profiles, yaw, pitch):
    candidates = []
    for name, ref in profiles.items():
        score = measure(eyes, ref)
        if score is None:
            continue
        cost = math.hypot((yaw-ref["yaw0"])/18,(pitch-ref["pitch0"])/14,(1-score)/.65)
        candidates.append((cost,name,score,ref))
    candidates.sort()
    if not candidates or candidates[0][0] > 1.25:
        return None
    if len(candidates)>1 and candidates[1][0]-candidates[0][0] < .22:
        return None
    return candidates[0][1:]
