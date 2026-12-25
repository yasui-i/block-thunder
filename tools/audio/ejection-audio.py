"""Convert the three supplied sets of ejection effects. No synthesized layers."""
import argparse
import importlib.util
import json
from pathlib import Path
import numpy as np
import banks

spec = importlib.util.spec_from_file_location("flight_audio", Path(__file__).with_name("flight-audio.py"))
fa = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fa)
events = {"canopy_eject": ("pilot_seat_eject", 320), "pilot_seat_eject": ("pilot_seat_eject", 480),
          "parachute_open": ("jump_out_parachute", 160)}

def export(folder):
    if folder:
        samples = {f"{stage}-{n:03}": "event:/aircraft/effects/" + event
                   for stage, (event, _) in events.items() for n in range(1, 4)}
        banks.KIND = ("effects",)
        banks.DOC = banks.WORK / "ejection"
        banks.extract(folder.resolve(), lambda _, name, links: name if samples.get(name) in links else None, samples)
    path = fa.ASSETS / "sounds.json"
    sounds = json.loads(path.read_text("utf8"))
    for stage, (_, distance) in events.items():
        variants = []
        for n in range(1, 4):
            x = fa.audio(fa.SAMPLES / f"{stage}-{n:03}.wav").mean(axis=1, keepdims=True)
            x = fa.ends(x, 32, 720)
            x *= min(.86 / np.abs(x).max(), .18 / x.std())
            sound = fa.write_ogg(f"{stage}_{n}", x)
            variants.append(dict(sound, attenuation_distance=distance))
        sounds[stage] = {"sounds": variants}
    path.write_text(json.dumps(sounds, ensure_ascii=False, indent=2)+"\n", encoding="utf8")

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("sound", type=Path, nargs="?")
    export(parser.parse_args().sound)
