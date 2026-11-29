"""Compare an original ONNX component and a compressed candidate on real input fixtures.
Run on a development computer, not inside Android. Requires numpy and onnxruntime.
Each NPZ contains the exact named model inputs for one representative real example.
This is a component gate, not a perceptual lip-sync or on-device benchmark.
"""
import argparse
import json
import pathlib
import time
import numpy as np
import onnxruntime as ort

def session(path):
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
    return ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("reference", type=pathlib.Path)
    p.add_argument("candidate", type=pathlib.Path)
    p.add_argument("fixtures", type=pathlib.Path)
    p.add_argument("--max-nrmse", type=float, required=True)
    p.add_argument("--min-cosine", type=float, required=True)
    p.add_argument("--report", type=pathlib.Path, default=pathlib.Path("comparison.json"))
    args = p.parse_args()
    if not np.isfinite(args.max_nrmse) or args.max_nrmse < 0 or not -1 <= args.min_cosine <= 1:
        p.error("Invalid numerical acceptance thresholds")
    files = sorted(args.fixtures.glob("*.npz"))
    if not files:
        p.error("No real NPZ input fixtures")
    # Each directory must contain only the model file and all its external data.
    def size(path):
        return sum(f.stat().st_size for f in path.parent.rglob("*") if f.is_file())
    if args.reference.parent.resolve() == args.candidate.parent.resolve():
        p.error("Use separate model directories, with external data included")
    ref, cand = session(args.reference), session(args.candidate)
    names = [x.name for x in ref.get_inputs()]
    if set(names) != {x.name for x in cand.get_inputs()}:
        p.error("Input contracts differ")
    outputs = [x.name for x in ref.get_outputs()]
    if set(outputs) != {x.name for x in cand.get_outputs()}:
        p.error("Output contracts differ")
    results = []
    for file in files:
        with np.load(file, allow_pickle=False) as fixture:
            feeds = {name: fixture[name] for name in names}
        ref.run(outputs, feeds)
        cand.run(outputs, feeds)
        t = time.perf_counter()
        a = ref.run(outputs, feeds)
        ref_ms = (time.perf_counter() - t) * 1000
        t = time.perf_counter()
        b = cand.run(outputs, feeds)
        cand_ms = (time.perf_counter() - t) * 1000
        for name, x, y in zip(outputs, a, b):
            if x.shape != y.shape:
                raise ValueError(f"Shape mismatch: {file} / {name}")
            x, y = x.astype(np.float64).ravel(), y.astype(np.float64).ravel()
            if not np.isfinite(x).all() or not np.isfinite(y).all():
                raise ValueError(f"Nonfinite output: {file} / {name}")
            norm = float(np.linalg.norm(x))
            err = float(np.linalg.norm(x-y))
            nrmse = err / max(norm, 1e-12)
            denom = norm * float(np.linalg.norm(y))
            cosine = float(np.dot(x,y)/denom) if denom > 0 else float(err == 0)
            results.append(dict(fixture=file.name, output=name, nrmse=nrmse,
                                cosine=cosine, reference_ms=ref_ms, candidate_ms=cand_ms))
    ref_bytes, cand_bytes = size(args.reference), size(args.candidate)
    passed = cand_bytes <= ref_bytes and all(
        r["nrmse"] <= args.max_nrmse and r["cosine"] >= args.min_cosine for r in results)
    report = dict(component_gate_passed=passed, reference_bytes=ref_bytes,
                  candidate_bytes=cand_bytes, cases=results,
                  note="Desktop CPU timings only; video quality and Android device tests still required.")
    args.report.write_text(json.dumps(report, indent=2, allow_nan=False), encoding="utf-8")
    print(json.dumps(report, indent=2, allow_nan=False))
    raise SystemExit(0 if passed else 1)

if __name__ == "__main__":
    main()
