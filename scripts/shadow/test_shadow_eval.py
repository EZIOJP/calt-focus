#!/usr/bin/env python3
"""Unit checks for shadow_eval.py. Run: python scripts/shadow/test_shadow_eval.py"""
import json
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import shadow_eval as se  # noqa: E402


def _row(i, domain, verdict, sim_goal, sim_anchor, state="NO_ACTIVE_BLOCK", sim_block=None):
    return {
        "ts": f"2026-11-29T10:{i:02d}:00Z", "tab_id": 1, "nav_seq": i, "domain": domain,
        "state": state, "domain_rule_verdict": verdict,
        "sim_goals": {"g1": sim_goal}, "sim_anchors": {"a1": sim_anchor},
        "sim_block": sim_block,
    }


def test_features_and_predict():
    f = se.features(_row(1, "docs.python.org", "TRUSTED", 0.80, 0.60))
    assert abs(f["margin"] - 0.20) < 1e-9
    assert f["drift"] is None
    assert se.predict(f, "NO_ACTIVE_BLOCK", t_margin=0.10, t_goal=0.5, t_drift=0.1) == "ON_TRACK"
    assert se.predict(f, "NO_ACTIVE_BLOCK", t_margin=0.25, t_goal=0.5, t_drift=0.1) == "DISTRACTED"


def test_break_rows_have_no_scores():
    assert se.features({"ts": "x", "tab_id": 1, "nav_seq": 1, "state": "BREAK",
                        "domain_rule_verdict": "WATCH"}) is None


def test_block_drift_gives_wrong_block():
    r = _row(2, "github.com", "TRUSTED", 0.85, 0.40, state="STUDY_BLOCK", sim_block=0.50)
    f = se.features(r)
    assert f["drift"] is not None and f["drift"] > 0.3
    assert se.predict(f, "STUDY_BLOCK", 0.05, 0.5, 0.1) == "WRONG_BLOCK"


def test_end_to_end_sweep_and_outputs():
    rows = []
    labels = {}
    # 30 distracted rows (high anchor sim), 30 on-track rows (high goal sim).
    for i in range(30):
        r = _row(i, "youtube.com", "WATCH", 0.62 + 0.001 * i, 0.70 + 0.002 * i)
        rows.append(r)
        labels[se.row_key(r)] = "DISTRACTED"
    for i in range(30, 60):
        r = _row(i, "docs.python.org", "TRUSTED", 0.85, 0.55 + 0.001 * i)
        rows.append(r)
        labels[se.row_key(r)] = "ON_TRACK"
    # Baseline-invisible distraction: trusted domain, but scores say distracted.
    r = _row(60, "news.example", "TRUSTED", 0.60, 0.80)
    rows.append(r)
    labels[se.row_key(r)] = "DISTRACTED"

    report = se.build_report(rows, labels, bad=0)
    assert report["rows_labeled"] == 61
    dvr = report["distracted_vs_rest"]
    assert dvr["embedding"]["f1"] >= dvr["domain_baseline"]["f1"]
    assert dvr["embedding"]["recall"] == 1.0, dvr
    assert any("150" in w for w in report["warnings"]), "small-sample warning expected"

    with tempfile.TemporaryDirectory() as tmp:
        jl = Path(tmp) / "shadow_classifications-2026-11-29.jsonl"
        jl.write_text("\n".join(json.dumps(r) for r in rows) + "\nnot json\n", encoding="utf-8")
        sidecar = Path(tmp) / "shadow_labels.json"
        sidecar.write_text(json.dumps({"schema_version": 1, "labels": labels}), encoding="utf-8")
        loaded, bad = se.load_rows([str(jl)])
        assert len(loaded) == 61 and bad == 1
        assert se.load_labels(str(sidecar)) == labels
        out = Path(tmp) / "alignment.jsonl"
        n = se.write_alignment(loaded, str(out), report["t_margin"], report["t_goal"], report["t_drift"])
        assert n == 61
        first = json.loads(out.read_text(encoding="utf-8").splitlines()[0])
        assert first["alignment"] in se.ALIGNMENT_CLASSES


def test_no_labels_still_reports():
    rows = [_row(1, "x.com", "UNKNOWN", 0.7, 0.6)]
    report = se.build_report(rows, {}, bad=0)
    assert report["rows_scored"] == 1 and report["rows_labeled"] == 0
    assert "t_margin" not in report


if __name__ == "__main__":
    tests = [v for k, v in list(globals().items()) if k.startswith("test_")]
    for t in tests:
        t()
        print(f"ok  {t.__name__}")
    print(f"{len(tests)} passed")
