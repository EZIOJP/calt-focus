#!/usr/bin/env python3
"""
Offline evaluation for the shadow-mode embedding gate (spec v0.2.1, section 14).

Reads shadow_classifications-*.jsonl (written by calt_msg_host, never by the
extension) and the label sidecar exported from extensions/calt-shadow-logger/tools/label.html.

It does three things, all offline:
  1. Derives features per row (margin, drift, best goal, best anchor).
  2. Sweeps thresholds on the labeled rows and compares the embedding predictor
     with the domain-rules baseline (domain_rule_verdict).
  3. Optionally writes a derived `alignment` value per row to a separate file.
     The logger never writes this: the spec forbids a verdict at log time.

Usage:
  python scripts/shadow/shadow_eval.py --logs data/productivity/behavior/shadow_classifications-*.jsonl --labels shadow_labels.json
  python scripts/shadow/shadow_eval.py --logs ... --labels ... --write-alignment alignment.jsonl --t-margin 0.05

BGE v1.5 similarities are compressed into roughly [0.6, 1], so absolute cut-offs
are unreliable. Thresholds are chosen from the labeled distribution, not from the
raw score values.
"""
from __future__ import annotations

import argparse
import glob
import json
import sys
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path

DISTRACTION_VERDICTS = {"WATCH", "SOCIAL", "UGC", "PORN_STRICT", "SENSITIVE"}
ALIGNMENT_CLASSES = ("ON_TRACK", "DISTRACTED", "WRONG_BLOCK", "NEUTRAL")
MIN_LABELED = 150
MIN_POSITIVES = 20


def row_key(r: dict) -> str:
    return f"{r.get('ts')}|{r.get('tab_id')}|{r.get('nav_seq')}"


def load_rows(patterns: list[str]) -> tuple[list[dict], int]:
    """Read JSONL rows. Returns (rows, bad_line_count). Bad lines are skipped, not fatal."""
    rows: list[dict] = []
    bad = 0
    paths: list[str] = []
    for p in patterns:
        matched = sorted(glob.glob(p))
        paths.extend(matched if matched else [p])
    for p in paths:
        path = Path(p)
        if not path.exists():
            continue
        with path.open("r", encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                if not line:
                    continue
                try:
                    obj = json.loads(line)
                except json.JSONDecodeError:
                    bad += 1
                    continue
                if isinstance(obj, dict):
                    rows.append(obj)
                else:
                    bad += 1
    return rows, bad


def load_labels(path: str | None) -> dict[str, str]:
    if not path:
        return {}
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    labels = data.get("labels", data) if isinstance(data, dict) else {}
    return {k: v for k, v in labels.items() if v in ALIGNMENT_CLASSES}


def _best(d: dict | None) -> float | None:
    if not isinstance(d, dict) or not d:
        return None
    vals = [v for v in d.values() if isinstance(v, (int, float))]
    return max(vals) if vals else None


def features(r: dict) -> dict | None:
    """Per-row features. None when the row carries no similarity fields (e.g. BREAK)."""
    goal_best = _best(r.get("sim_goals"))
    anchor_best = _best(r.get("sim_anchors"))
    sim_block = r.get("sim_block")
    if goal_best is None and anchor_best is None and not isinstance(sim_block, (int, float)):
        return None
    if r.get("state") == "STUDY_BLOCK" and isinstance(sim_block, (int, float)) and anchor_best is not None:
        margin = sim_block - anchor_best
        drift = (goal_best - sim_block) if goal_best is not None else None
        goal_for_on_track = sim_block
    else:
        margin = (goal_best - anchor_best) if (goal_best is not None and anchor_best is not None) else None
        drift = None
        goal_for_on_track = goal_best
    if margin is None:
        return None
    return {
        "margin": margin,
        "drift": drift,
        "goal_for_on_track": goal_for_on_track,
        "goal_best": goal_best,
        "anchor_best": anchor_best,
    }


def predict(f: dict, state: str | None, t_margin: float, t_goal: float, t_drift: float) -> str:
    """Embedding alignment predictor. Thresholds come from the labeled sweep."""
    if f["margin"] < t_margin:
        return "DISTRACTED"
    if f["drift"] is not None and f["drift"] > t_drift and state == "STUDY_BLOCK":
        return "WRONG_BLOCK"
    if f["goal_for_on_track"] is not None and f["goal_for_on_track"] >= t_goal:
        return "ON_TRACK"
    return "NEUTRAL"


def baseline(r: dict) -> str:
    return "DISTRACTED" if r.get("domain_rule_verdict") in DISTRACTION_VERDICTS else "NEUTRAL"


def binary_scores(pred_pos: list[bool], truth_pos: list[bool]) -> dict:
    tp = sum(1 for p, t in zip(pred_pos, truth_pos) if p and t)
    fp = sum(1 for p, t in zip(pred_pos, truth_pos) if p and not t)
    fn = sum(1 for p, t in zip(pred_pos, truth_pos) if not p and t)
    tn = len(truth_pos) - tp - fp - fn
    precision = tp / (tp + fp) if (tp + fp) else 0.0
    recall = tp / (tp + fn) if (tp + fn) else 0.0
    f1 = (2 * precision * recall / (precision + recall)) if (precision + recall) else 0.0
    return {"tp": tp, "fp": fp, "fn": fn, "tn": tn, "precision": precision, "recall": recall, "f1": f1}


def sweep_margin(labeled: list[tuple[dict, dict, str]]) -> tuple[float, list[tuple[float, dict]]]:
    """Pick t_margin that maximises F1 for DISTRACTED vs rest on labeled rows."""
    truth = [lab == "DISTRACTED" for _, _, lab in labeled]
    margins = sorted({f["margin"] for _, f, _ in labeled})
    if len(margins) > 200:
        step = len(margins) / 200
        margins = [margins[int(i * step)] for i in range(200)]
    results: list[tuple[float, dict]] = []
    best_t, best_f1 = margins[0] if margins else 0.0, -1.0
    for t in margins:
        pred = [f["margin"] < t for _, f, _ in labeled]
        s = binary_scores(pred, truth)
        results.append((t, s))
        if s["f1"] > best_f1:
            best_f1, best_t = s["f1"], t
    return best_t, results


def quantiles(values: list[float], qs=(0.05, 0.25, 0.5, 0.75, 0.95)) -> dict:
    if not values:
        return {}
    v = sorted(values)
    out = {}
    for q in qs:
        idx = min(len(v) - 1, max(0, int(round(q * (len(v) - 1)))))
        out[f"p{int(q * 100):02d}"] = round(v[idx], 4)
    return out


def ambiguous_per_hour(feats: list[tuple[dict, dict]], t_margin: float, band: float) -> dict:
    per_hour: Counter = Counter()
    for r, f in feats:
        if abs(f["margin"] - t_margin) <= band:
            ts = str(r.get("ts", ""))
            try:
                dt = datetime.fromisoformat(ts.replace("Z", "+00:00"))
                per_hour[dt.strftime("%Y-%m-%dT%H")] += 1
            except ValueError:
                per_hour["unparsed"] += 1
    return dict(sorted(per_hour.items()))


def build_report(rows: list[dict], labels: dict[str, str], bad: int,
                 t_margin_override: float | None = None) -> dict:
    scored: list[tuple[dict, dict]] = []
    skipped_no_scores = 0
    for r in rows:
        f = features(r)
        if f is None:
            skipped_no_scores += 1
            continue
        scored.append((r, f))

    labeled = []
    for r, f in scored:
        lab = labels.get(row_key(r))
        if lab:
            labeled.append((r, f, lab))

    report: dict = {
        "rows_total": len(rows),
        "rows_scored": len(scored),
        "rows_no_scores": skipped_no_scores,
        "rows_labeled": len(labeled),
        "label_counts": dict(Counter(lab for _, _, lab in labeled)),
        "score_quantiles": {
            "margin": quantiles([f["margin"] for _, f in scored]),
            "goal_best": quantiles([f["goal_best"] for _, f in scored if f["goal_best"] is not None]),
            "anchor_best": quantiles([f["anchor_best"] for _, f in scored if f["anchor_best"] is not None]),
        },
        "warnings": [],
    }
    if bad:
        report["warnings"].append(f"{bad} unreadable line(s) skipped")
    if len(labeled) < MIN_LABELED:
        report["warnings"].append(
            f"only {len(labeled)} labeled rows; spec asks for ~{MIN_LABELED} before choosing thresholds")
    positives = sum(1 for _, _, lab in labeled if lab == "DISTRACTED")
    if positives < MIN_POSITIVES:
        report["warnings"].append(
            f"only {positives} DISTRACTED labels; the threshold choice is not reliable yet")

    if not labeled:
        report["warnings"].append("no labeled rows matched; nothing to sweep")
        return report

    t_margin, sweep = (t_margin_override, None)
    if t_margin is None:
        t_margin, sweep = sweep_margin(labeled)
    truth_dist = [lab == "DISTRACTED" for _, _, lab in labeled]

    emb_pred = [f["margin"] < t_margin for _, f, _ in labeled]
    base_pred = [baseline(r) == "DISTRACTED" for r, _, _ in labeled]
    report["t_margin"] = round(t_margin, 4)
    report["distracted_vs_rest"] = {
        "embedding": binary_scores(emb_pred, truth_dist),
        "domain_baseline": binary_scores(base_pred, truth_dist),
    }

    # Full 4-class agreement for the chosen thresholds (sanity view, not the headline).
    t_goal = _pick_goal_threshold(labeled, t_margin)
    t_drift = 0.1
    agree = Counter()
    for r, f, lab in labeled:
        agree[(lab, predict(f, r.get("state"), t_margin, t_goal, t_drift))] += 1
    report["confusion_4class"] = {f"{a}->{b}": n for (a, b), n in sorted(agree.items())}
    report["t_goal"] = round(t_goal, 4)
    report["t_drift"] = t_drift

    if sweep is not None:
        report["sweep_top"] = [
            {"t_margin": round(t, 4), **{k: round(v, 3) if isinstance(v, float) else v for k, v in s.items()}}
            for t, s in sorted(sweep, key=lambda x: -x[1]["f1"])[:5]
        ]

    report["ambiguous_per_hour"] = ambiguous_per_hour(scored, t_margin, band=0.02)
    report["per_domain_labels"] = _per_domain(labeled)
    return report


def _pick_goal_threshold(labeled, t_margin: float) -> float:
    """Median goal similarity of rows the margin rule calls on-task. Keeps ON_TRACK honest."""
    on = [f["goal_for_on_track"] for _, f, lab in labeled
          if f["margin"] >= t_margin and f["goal_for_on_track"] is not None and lab == "ON_TRACK"]
    if not on:
        return 0.0
    on.sort()
    return on[len(on) // 2]


def _per_domain(labeled) -> dict:
    per: dict = defaultdict(Counter)
    for r, _, lab in labeled:
        per[str(r.get("domain", "?"))][lab] += 1
    return {d: dict(c) for d, c in sorted(per.items(), key=lambda kv: -sum(kv[1].values()))[:15]}


def write_alignment(rows: list[dict], out_path: str, t_margin: float, t_goal: float, t_drift: float) -> int:
    n = 0
    with Path(out_path).open("w", encoding="utf-8") as fh:
        for r in rows:
            f = features(r)
            if f is None:
                continue
            rec = {
                "ts": r.get("ts"), "tab_id": r.get("tab_id"), "nav_seq": r.get("nav_seq"),
                "domain": r.get("domain"), "state": r.get("state"),
                "alignment": predict(f, r.get("state"), t_margin, t_goal, t_drift),
                "margin": round(f["margin"], 4),
                "drift": None if f["drift"] is None else round(f["drift"], 4),
                "domain_rule_verdict": r.get("domain_rule_verdict"),
            }
            fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
            n += 1
    return n


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--logs", nargs="+", required=True, help="JSONL paths or globs")
    ap.add_argument("--labels", help="shadow_labels.json exported from tools/label.html")
    ap.add_argument("--t-margin", type=float, default=None, help="fix the margin threshold instead of sweeping")
    ap.add_argument("--write-alignment", metavar="OUT.jsonl", help="write derived alignment per row")
    args = ap.parse_args(argv)

    rows, bad = load_rows(args.logs)
    labels = load_labels(args.labels)
    report = build_report(rows, labels, bad, t_margin_override=args.t_margin)
    print(json.dumps(report, indent=2, ensure_ascii=False))

    if args.write_alignment:
        if "t_margin" not in report:
            print("cannot write alignment: no t_margin (need labels or --t-margin)", file=sys.stderr)
            return 2
        n = write_alignment(rows, args.write_alignment, report["t_margin"],
                            report.get("t_goal", 0.0), report.get("t_drift", 0.1))
        print(f"wrote {n} alignment rows -> {args.write_alignment}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
