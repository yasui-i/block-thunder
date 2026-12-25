"""Prepare the J-16 recordings and flight-deck samples for the Block Thunder test build."""
from pathlib import Path
import argparse
import hashlib
import json
import subprocess
import wave
import sys
import imageio_ffmpeg
import numpy as np
from scipy import signal

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "local-assets/assets/block_thunder"
DOC = ROOT / "docs/sound"
SAMPLES = ROOT / ".study/samples"
FF = imageio_ffmpeg.get_ffmpeg_exe()
RATE = 48000
DIGESTS = {
    "19.57.43.22": "b4d11e953181811187bde48afd4a42df3904976eabf6ae7de326b2492706123a",
    "19.59.10.23": "bb77df720569d99ea3e18114eae818cbede1e79424bfc682dee8f6612b53d8fd",
    "20.02.57.24": "faf21fc793e8eb959227f93a99dffc16d671159a413e8c06505952c039448fff",
}


def audio(path):
    raw = subprocess.check_output([FF, "-nostdin", "-v", "error", "-i", str(path),
        "-map", "0:a:0", "-ac", "2", "-ar", str(RATE), "-f", "f32le", "-"])
    return np.frombuffer(raw, "<f4").reshape(-1, 2).astype(float)


def capture(folder, tag):
    path = folder / f"War Thunder 2026.12.18 - {tag}.mp4"
    if hashlib.sha256(path.read_bytes()).hexdigest() != DIGESTS[tag]:
        raise ValueError(f"Unexpected recording for {tag}, timestamps would be invalid")
    return audio(path)


def cut(x, a, b):
    return x[round(a * RATE):round(b * RATE)].copy()


def ramp(n):
    return (.5 - .5 * np.cos(np.linspace(0, np.pi, n)))[:, None]


def ends(x, attack, release):
    out = x.copy()
    if attack:
        out[:attack] *= ramp(attack)
    if release:
        out[-release:] *= ramp(release)[::-1]
    return out


def loop(x, start, duration, overlap, same=False):
    # Retain exactly 'duration'. Blend the corresponding lead-in from the next cycle.
    n, j, k = map(lambda seconds: round(seconds * RATE), (overlap, start, duration))
    out = x[j:j+k].copy()
    a, b = out[:n], x[j+k:j+k+n]
    window = ramp(n)
    if same:
        rho = np.corrcoef(a.ravel(), b.ravel())[0,1]
        print("Loop overlap correlation", round(rho, 4))
        assert rho > .93
        a[:] = a * window + b * (1-window)
    else:
        a[:] = a * np.sqrt(window) + b * np.sqrt(1-window)
    return out


def cabin():
    # Join the original stereo cabin transients before encoding. Preserve the
    # native 2048/44100 s rhythm instead of scheduling short shots on client ticks.
    def read(stage, i):
        p = SAMPLES / f"gsh_30_1_{stage}interior-{i:03d}.wav"
        with wave.open(str(p)) as w:
            assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (44100, 2, 2)
            return np.frombuffer(w.readframes(w.getnframes()), "<i2").reshape(-1, 2) / 32768

    def join(parts):
        return signal.resample_poly(np.concatenate(parts), 160, 147, axis=0)

    def edge(x):
        return ends(x, 34, 38)

    shots = [edge(read("", i)) for i in range(1, 7)]
    order = (1, 5, 2, 4, 3, 0, 2, 3, 1, 0, 4, 5, 3, 4, 0, 2, 5, 1)
    body = join([shots[i] for i in order])
    gain = .252 / body.std()
    first, tails = [], []
    for i in (1, 2, 3):
        tail = ends(read("last_", i), 24, 480)
        first.append(join([edge(read("first_", i)), tail]) * gain)
        tails.append(join([tail]) * gain)
    return first, [ends(body, 12, 12) * gain], tails


def write_ogg(name, x):
    path = ASSETS / "sounds" / f"wt_{name}.ogg"
    assert np.isfinite(x).all() and np.max(np.abs(x)) < .98, name
    subprocess.run([FF, "-nostdin", "-v", "error", "-y", "-f", "f32le", "-ar", str(RATE),
        "-ac", str(x.shape[1]), "-i", "-", "-c:a", "libvorbis", "-q:a", "8", str(path)],
        input=x.astype("<f4").tobytes(), check=True)
    decoded = audio(path)
    print(name, len(x), len(decoded), "peak", round(float(abs(decoded).max()), 3))
    assert np.max(np.abs(decoded)) < 1
    return {"name": "block_thunder:" + path.stem, "preload": True}


def preview(name, clips, gain):
    mix = np.concatenate(clips) * gain
    assert np.max(np.abs(mix)) < 1
    with wave.open(str(DOC / (name + ".wav")), "wb") as w:
        w.setparams((2, 2, RATE, 0, "NONE", ""))
        w.writeframes(np.round(mix * 32767).astype("<i2").tobytes())


def powerplant():
    # Isolated exterior AL-31F layers. A screen recording would also loop
    # other in-game sounds, including any cockpit warnings heard at the time.
    def source(stage):
        x = audio(SAMPLES / f"{stage}_su_27_exterior.wav")
        assert x.shape == (8 * RATE, 2)
        return signal.sosfiltfilt(signal.butter(2, 18, fs=RATE, btype="highpass", output="sos"), x, axis=0)

    def level(x, db=0):
        return x * (10 ** (db / 20) / x.std())

    idle, dry, burner = map(source, ("idle", "max", "afterburner"))
    # The bank has no separate mid-power sample. Shift the two neighboring
    # layers in opposite directions so they don't double in phase with them.
    up = signal.resample_poly(idle, 8, 9, axis=0)
    down = signal.resample_poly(dry, 8, 7, axis=0)
    mid = .70 * level(up) + .71 * level(down[RATE:RATE+len(up)])
    layers = {
        "idle": level(loop(idle, 0, 7.75, .25), -29.3),
        "mid": level(loop(mid, 0, 6.75, .32), -27.5),
        "dry": level(loop(dry, 0, 7.75, .25), -21.3),
        "burner": level(loop(burner, 0, 7.75, .25), -16.5),
    }
    path = ASSETS / "sounds.json"
    events = json.loads(path.read_text(encoding="utf8"))
    for key, clip in layers.items():
        name = "j16_engine_" + key
        events[name] = {"sounds": [write_ogg(name, clip)]}
        layers[key] = audio(ASSETS / "sounds" / ("wt_" + name + ".ogg"))
        decoded = layers[key]
        seam = np.abs(decoded[0] - decoded[-1]) / np.diff(decoded, axis=0).std(axis=0)
        assert len(decoded) == len(clip) and max(seam) < 5, (key, len(decoded), seam)
    path.write_text(json.dumps(events, indent=2) + "\n", encoding="utf8")
    engine_preview(layers)


def flyby():
    # Pairs at 18.76 and 19.51 in 19.39.17.60. Both have a synchronous
    # missile boom. Only the first pass also matches a distant boom.
    path = ASSETS / "sounds.json"
    events = json.loads(path.read_text(encoding="utf8"))
    boom = audio(SAMPLES / "sonic_boom_far-002.wav").mean(axis=1)
    offset = 39572 - 36136
    clips = []
    for fast in (False, True):
        name = "missile_pass" + ("_fast" if fast else "")
        variants = []
        for index in (1, 2):
            sample = audio(SAMPLES / f"rocket_fly_by-{index:03d}.wav").mean(axis=1)
            mix = sample * .52
            if fast:
                crack = audio(SAMPLES / f"missile_sonic_boom-{index+1:03d}.wav").mean(axis=1)
                mix = sample * .30
                mix[:len(crack)] += crack * .88
                if index == 1:
                    mix[offset:] += boom[:len(mix)-offset] * .16
            mix *= min(1, .88 / abs(mix).max())
            key = f"{name}_{index}"
            variants.append(write_ogg(key, ends(mix[:,None], 48, 3600)))
            if fast:
                clips.append(audio(ASSETS / "sounds" / ("wt_" + key + ".ogg")))
        events[name] = {"sounds": variants}
    path.write_text(json.dumps(events, indent=2) + "\n", encoding="utf8")
    preview("missile-pass", clips, .8)
    # Audition the second pass at the local mixer gains. Leave the wreck
    # until the later terrain collision shown in the supplied recording.
    mix = np.zeros((RATE * 10, 2))
    mix[:len(clips[1])] = clips[1] * .84
    for seconds, name, gain in ((.10, "missile", .73), (1.50, "aircraft", .82)):
        start = round(seconds*RATE)
        wavelet = audio(ASSETS / "sounds" / f"wt_{name}_explosion.ogg")
        mix[start:start+len(wavelet)] += wavelet * gain
    preview("missile-impact", [mix], .92/np.max(np.abs(mix)))


def incoming():
    path = ASSETS / "sounds.json"
    events = json.loads(path.read_text(encoding="utf8"))
    # Match the 0.15455 s pulse period in the supplied 19.49.48.20 recording.
    # Pack several pulses into a single loop to avoid accumulating decoder padding.
    pulse = audio(SAMPLES / "missile_launch.wav")
    assert abs(len(pulse) - 7419) < 4
    alert = np.tile(pulse, (16, 1))
    events["incoming"] = {"sounds": [write_ogg("missile_launch", alert)]}
    path.write_text(json.dumps(events, indent=2) + "\n", encoding="utf8")
    preview("incoming", [audio(ASSETS / "sounds/wt_missile_launch.ogg")], .48)


def engine_preview(layers):
    # Offline audition of the encoded layers at normal external-view gain.
    t = np.arange(14*RATE)/RATE
    throttle = np.interp(t, [0,1.4,5.7,7.8,8.25,11,11.35,14], [0,0,1,1,1.1,1.1,1,0])
    power = np.interp(throttle, [0,.52,1,1.1], [0,1,2,3])
    mix = np.zeros((len(t), 2))
    for i, clip in enumerate(layers.values()):
        gain = np.sqrt(np.maximum(0, 1-np.abs(power-i)))
        mix += clip[np.arange(len(t)) % len(clip)] * gain[:,None]
    preview("j16-engine", [ends(mix, 500, 2400)], 1)


def main(folder):
    burst = capture(folder, "19.57.43.22")
    tap = capture(folder, "19.59.10.23")
    locked = capture(folder, "20.02.57.24")
    # In the third tap the HUD drops from 108 to 107. The next attack is at 3.904.
    # The previous tap's distant tail is still present before the new transient.
    single = ends(cut(tap, 3.024, 3.886), 116, 3600)
    body = loop(burst, 1.987, 96 * 2048 / 44100, .026)
    tail = ends(cut(burst, 6.996, 8.540), 144, 2700)
    # External sounds are spatial for nearby spectators, so encode true mono.
    exterior = [[x.mean(axis=1, keepdims=True) * .76] for x in (single, body, tail)]
    interior = cabin()

    # Search is isolated in the parked recording. Retain the stereo image.
    # During lock the aircraft bed and intermittent alerts are audible outside
    # the coherent 1.8-2.4 kHz group. Preserve its vibrato and sidebands.
    search = loop(burst, 13.83, 3.36, .08, same=True)
    filt = signal.butter(8, (1730, 2460), fs=RATE, btype="bandpass", output="sos")
    track = loop(signal.sosfiltfilt(filt, locked, axis=0), 5.56, 3.36, .08, same=True)
    # Playback at 1/8 gain restores the recorded levels in the game.
    path = ASSETS / "sounds.json"
    events = json.loads(path.read_text(encoding="utf8"))
    for event, label, clip in [("seeker_search", "pl8b_search", search), ("seeker_track", "pl8b_lock", track)]:
        events[event] = {"sounds": [write_ogg(label, clip * 8)]}
    for view, groups in [("close", exterior), ("interior", interior)]:
        for stage, clips in zip(("first_", "", "last_"), groups):
            event = f"cannon_{stage}{view}"
            variants = []
            for i, clip in enumerate(clips, 1):
                node = write_ogg(f"j16_{stage}{view}_{i}", clip)
                if view == "close":
                    node["attenuation_distance"] = 112
                variants.append(node)
            events[event] = {"sounds": variants}
    path.write_text(json.dumps(events, indent=2) + "\n", encoding="utf8")

    # Audition from the actual encoded files, without engine or game ambience.
    def sample(key):
        resource = events[key]["sounds"][0]["name"].split(":")[1]
        return audio(ASSETS / "sounds" / (resource + ".ogg"))

    silence = np.zeros((RATE // 3, 2))
    for view in ("close", "interior"):
        a = sample("cannon_first_" + view)
        b = sample("cannon_" + view)
        c = sample("cannon_last_" + view)
        sustain = np.tile(b, (3,1))
        preview("j16-" + view, [a, silence, a[:2400], sustain[:12000], c, silence,
            a[:2400], sustain[:96000], c], .75)
    preview("pl8b", [sample("seeker_search")[:96000], sample("seeker_track")[:144000],
        sample("seeker_search")[:48000]], .55)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recordings", type=Path)
    parser.add_argument("--engine-only", action="store_true")
    parser.add_argument("--flyby-only", action="store_true")
    args = parser.parse_args()
    if not args.engine_only:
        flyby()
    if args.flyby_only:
        sys.exit(0)
    if not args.engine_only:
        main(args.recordings)
        incoming()
    powerplant()
