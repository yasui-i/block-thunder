"""Prepare one-shot ignition sounds from the supplied aircraft engine bank."""
import argparse
import importlib.util
import json
from pathlib import Path
import numpy as np
import banks

spec = importlib.util.spec_from_file_location("flight_audio", Path(__file__).with_name("flight-audio.py"))
fa = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fa)


def choose(kind, name, events):
    if name.startswith('afterburner_start_su_27_') and any('engine05_aL_31f_WEP' in e for e in events):
        return name
    if name.startswith('afterburner-') and 'event:/aircraft/engines/engine05_f110_WEP' in events:
        return 'f110_' + name


def read(stage, n):
    name = stage if stage.startswith("f110_") else "afterburner_start_su_27_" + stage
    return fa.audio(fa.SAMPLES / f"{name}-{n:03}.wav").mean(axis=1, keepdims=True)


def export():
    path = fa.ASSETS / "sounds.json"
    events = json.loads(path.read_text(encoding="utf8"))
    for kind, count in (("al", 3), ("cockpit", 3), ("f110", 8)):
        # Positional samples must be mono. The pilot can reuse the same audio
        # via a separate event to keep the two engine sliders independent.
        variants = []
        for n in range(1, count+1):
            if kind == "cockpit":
                x = np.hstack([read("cockpit_l", n), read("cockpit_r", n)])
            else:
                x = read("exterior" if kind == "al" else "f110_afterburner", n)
            x = fa.ends(x, 64, 2400)
            windows = x[:len(x)//2400*2400].reshape(-1, 2400*x.shape[1])
            x *= min(.42 / windows.std(axis=1).max(), .91 / np.abs(x).max())
            variants.append(fa.write_ogg(f"remote_ignite_{kind}_{n}", x))
        events["jet_engine_ignite_" + kind] = {"sounds": variants}
        if kind != "cockpit":
            events["remote_ignite_" + kind] = {"sounds": variants}
    path.write_text(json.dumps(events, ensure_ascii=False, indent=2)+"\n",encoding="utf8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("sound",type=Path,nargs="?")
    args = parser.parse_args()
    if args.sound:
        banks.KIND = ("engines",)
        banks.DOC = banks.WORK / "burner"
        banks.extract(args.sound.resolve(), choose)
    export()
