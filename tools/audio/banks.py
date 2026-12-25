"""Index local aviation banks, retaining GUID links. Only the supplied PC build is supported."""

from pathlib import Path
import struct, re, argparse, csv, json, hashlib, tempfile, wave
from ctypes import (
    WinDLL,
    c_void_p,
    c_uint,
    c_int,
    c_float,
    byref,
    string_at,
    create_string_buffer,
)
from collections import defaultdict

ROOT = Path(__file__).resolve().parents[2]
DOC = ROOT / "docs" / "sound"
WORK = ROOT / ".study" / "samples"
KIND = ("gui", "guns", "common", "effects", "engines", "ambient")


def event_names(d):
    def uint(a):
        return int.from_bytes(d[a : a + 4], "little")

    # STDT version 1, compact count fields retain the low bit as a flag.
    if uint(0) != 1 or d[8:10] != b"\x08\x00":
        raise ValueError("Unsupported string table")
    nodes = 10
    ids = nodes + 8 * ((uint(4) & 65535) >> 1) + 6
    strings = ids + 16 * ((uint(ids - 6) & 65535) >> 1) + 4
    if d[ids - 2 : ids] != b"\x10\x00" or d[strings : strings + 8] != b"b\x00ank:/\x00":
        raise ValueError("Unexpected name tree")
    table = {}

    def read(i, base):
        a = nodes + i * 8
        ofs = uint(a) & 0xFFFFFF
        child = uint(a + 3) >> 8
        if ofs != 0xFFFFFF:
            off = strings + ofs
            base += d[off : d.index(0, off)].decode("utf8")
        if d[a + 7]:
            for j in range(child, child + d[a + 7]):
                read(j, base)
        else:
            guid = d[ids + 16 * child : ids + 16 * (child + 1)]
            table[guid] = base

    read(0, "")
    return table


def chunks(data, a=12, b=None):
    if b == None:
        b = len(data)
    while a + 8 <= b:
        k, n = struct.unpack_from("<4sI", data, a)
        if k == b"LIST":
            yield from chunks(data, a + 12, a + 8 + n)
        else:
            yield k.decode("ascii"), data[a + 8 : a + 8 + n]
        a += 8 + n + (n & 1)


def analyze(p, kind, ids):
    data = (p / ("aircraft_" + kind + ".bank")).read_bytes()
    assets = (p / ("aircraft_" + kind + ".assets.bank")).read_bytes()
    samples = {}
    blocks = []
    for k, v in chunks(assets):
        if k == "WAV ":
            samples[v[:16]] = struct.unpack_from("<II", v, 18)
        if k == "SNDH":
            for off, size in struct.iter_unpack("<II", v[4:]):
                if assets[off : off + 4] != b"FSB5":
                    raise ValueError("Unexpected format")
                blocks.append((off, size))
    names = {}
    for b, (off, size) in enumerate(blocks):
        version, n, h, t, length, codec = struct.unpack_from("<6I", assets, off + 4)
        if not (version == 1 and t and 60 + h + t + length <= size):
            raise ValueError("Missing names")
        start = off + 60 + h
        for i, a in enumerate(struct.unpack_from(f"<{n}I", assets, start)):
            names[b, i] = assets[
                start + a : assets.index(0, start + a, start + t)
            ].decode()
    if set(names) != set(samples.values()):
        raise ValueError("Wave ID mismatch")
    # Follow GUID references from event to timeline/parameter, playlist and wave instrument.
    records = {}
    events = {}
    for k, v in chunks(data):
        if k in ("EVTB", "TLNB", "PMLB", "WAIB", "MUIB", "SPIB", "EVIB"):
            last = v[:16]
            records[last] = v[16:]
            if k == "EVTB":
                events[last] = ids.get(last, "")
        if k == "PLST":
            records[last] += v
    linked = defaultdict(set)
    for guid, path in events.items():
        if not path:
            continue
        pending = [guid]
        checked = set()
        while pending:
            obj = pending.pop()
            if obj in checked:
                continue
            checked.add(obj)
            payload = records[obj]
            for i in range(len(payload) - 15):
                key = payload[i : i + 16]
                if key in samples:
                    linked[samples[key]].add(path)
                if key in records:
                    pending.append(key)
    return assets, blocks, names, linked, events


def index(p):
    strings = next(
        v
        for k, v in chunks((p / "masterbank.strings.bank").read_bytes())
        if k == "STDT"
    )
    return event_names(strings)


def ok(code):
    if code:
        raise RuntimeError("FMOD result " + str(code))


def decode(core, ctx, path, names, b, selected, dest=WORK):
    sound = c_void_p()
    ok(core.FMOD_System_CreateSound(ctx, str(path).encode(), 0x100, None, byref(sound)))
    try:
        for i, alias in selected:
            sub = c_void_p()
            ok(core.FMOD_Sound_GetSubSound(sound, i, byref(sub)))
            label = create_string_buffer(256)
            ok(core.FMOD_Sound_GetName(sub, label, len(label)))
            if label.value.decode() != names[b, i]:
                raise ValueError("Sample ID mismatch")
            length, channels, bits, rate = c_uint(), c_int(), c_int(), c_float()
            ok(core.FMOD_Sound_GetLength(sub, byref(length), 4))
            ok(core.FMOD_Sound_GetFormat(sub, None, None, byref(channels), byref(bits)))
            ok(core.FMOD_Sound_GetDefaults(sub, byref(rate), None))
            if bits.value != 16:
                raise ValueError("PCM16 required")
            ptr, tail, n, m = c_void_p(), c_void_p(), c_uint(), c_uint()
            ok(
                core.FMOD_Sound_Lock(
                    sub, 0, length, byref(ptr), byref(tail), byref(n), byref(m)
                )
            )
            try:
                raw = string_at(ptr, n.value) + (
                    string_at(tail, m.value) if tail else b""
                )
            finally:
                ok(core.FMOD_Sound_Unlock(sub, ptr, tail, n, m))
            if len(raw) != length.value or not any(raw):
                raise ValueError("Incomplete PCM")
            with wave.open(str(dest / (alias + ".wav")), "wb") as wav:
                wav.setparams((channels.value, 2, int(rate.value), 0, "NONE", ""))
                wav.writeframes(raw)
    finally:
        ok(core.FMOD_Sound_Release(sound))


def extract(p, select, required=(), *, kinds=KIND, dest=WORK, catalog=DOC / "aircraft.csv"):
    dest.mkdir(parents=True, exist_ok=True)
    dll = p.parent / "win64" / "fmod64.dll"
    if (
        hashlib.sha256(dll.read_bytes()).hexdigest()
        != "e3508221439c073ec01391680d14125c7b72bb32280bdc0a90d980a2ae143fd2"
    ):
        raise ValueError("Use the matching FMOD 1.10.10 build")
    core = WinDLL(str(dll.resolve()))
    ctx = c_void_p()
    ok(core.FMOD_System_Create(byref(ctx)))
    ok(core.FMOD_System_SetOutput(ctx, 4))  # FMOD_OUTPUTTYPE_NOSOUND_NRT
    ok(core.FMOD_System_Init(ctx, 32, 0, None))
    DOC.mkdir(parents=True, exist_ok=True)
    ids = index(p)
    rows = []
    decoded = set()
    try:
        for kind in kinds:
            assets, blocks, names, linked, events = analyze(p, kind, ids)
            print(
                kind,
                len(names),
                len(linked),
                "events with paths",
                sum(bool(x) for x in events.values()),
                "of",
                len(events),
            )
            for (b, i), name in names.items():
                rows.append([kind, b, i, name, " | ".join(sorted(linked[b, i]))])
            for b, (start, size) in enumerate(blocks):
                selected = []
                for (bank, i), name in names.items():
                    if b != bank:
                        continue
                    alias = select(kind, name, linked[b, i])
                    if alias:
                        if not re.fullmatch("[a-zA-Z0-9_-]+", alias):
                            raise ValueError(alias)
                        selected.append((i, alias))
                        decoded.add(alias)
                if selected:
                    with tempfile.TemporaryDirectory(dir=dest) as temp:
                        f = Path(temp) / "block.fsb"
                        f.write_bytes(assets[start : start + size])
                        decode(core, ctx, f, names, b, selected, dest)
    finally:
        ok(core.FMOD_System_Release(ctx))
    missing = set(required) - decoded
    if missing:
        raise ValueError(f"Missing samples {missing}")
    if catalog is None:
        return
    with catalog.open("w", encoding="utf-8-sig", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(
            ["aircraft 音效包", "采样分组", "序号", "采样名称", "可追溯的事件路径"]
        )
        writer.writerows(rows)


# Voice warnings are separate from electronic RWR tones. Names repeat across pilots.
VOICE_ENUM = ROOT / "src/main/java/net/block_thunder/audio/CockpitVoice.java"
VWS = tuple("vws_" + name.lower() for name in
            re.findall(r"^    ([A-Z_]+)\(\d+,\d+(?:,\d+)?\)[,;]$", VOICE_ENUM.read_text(encoding="utf8"), re.M))
AIRBRAKE = {
    "airbrake_start": ("airbrake_start_01", .55),
    "airbrake_move": ("airbrake_loop_01", 1),
    "airbrake_end": ("airbrake_end_01", .58),
}
RWR = {"rwr_lock":"radar_lock","rwr_scan":"contact_oneshot","rwr_special":"special_contact"}
FLARES = {
    "flare_outside": ("flare_launcher_outside", "flare_tail", 0, .50, .15),
    "flare_inside": ("flare_launcher_inside", "shooting_interior", 4, .22, .43),
    "flare_far": ("flare_launcher_outside_ai", "flare_far", 0, 0, .62),
}

# The PC bank shares the interior launcher layers and the distant transient.
CHAFF = {
    "chaff_outside": (("flare", .32), ("pyropatron", .34), ("rustle", .32)),
    "chaff_far": (("flare_far", .58), ("rustle", .24)),
    "mixed_outside": (("flare", .43), ("flare_tail", .14), ("pyropatron", .2), ("rustle", .24)),
}


ENGINE_SAMPLES = ("idle_su_27_exterior", "max_su_27_exterior", "afterburner_su_27_exterior")


def select(kind, name, links):
    if kind == "effects" and name in ("rocket_fly_by-001", "rocket_fly_by-002") and "event:/aircraft/effects/rocket_passby" in links:
        return name
    if (kind == "effects" and name in ("missile_sonic_boom-002","missile_sonic_boom-003")
            and "event:/aircraft/effects/missile_sonic_boom" in links):
        return name
    if kind == "guns" and name == "sonic_boom_far-002" and "event:/aircraft/weapon/missile_med_fly" in links:
        return name
    if kind == "engines" and name in ENGINE_SAMPLES and "event:/aircraft/engines/engine05_aL_31f_WEP" in links:
        return name
    if kind == "gui" and name in RWR.values() and "event:/aircraft/gui/alarm_radar" in links:
        return name
    if kind == "gui" and name in VWS and "event:/aircraft/gui/vws/xiao906/" + name in links:
        return name
    if kind == "guns":
        if "event:/aircraft/weapon/chaff_launcher_outside" in links and name.startswith(("pyropatron-", "rustle-")):
            return name
        for event, layer, offset, _, _ in FLARES.values():
            if "event:/aircraft/weapon/" + event in links and (
                name.startswith("flare-") or name.startswith(layer+"-")):
                return name
    if kind == "effects":
        if name in {sample for sample, _ in AIRBRAKE.values()} and "event:/aircraft/effects/airbrake" in links:
            return name
    if kind == "guns" and name in CABIN_SAMPLES:
        if "event:/aircraft/weapon/gsh_30_1_inside" not in links:
            raise ValueError("Gun event mismatch")
        return name
    if kind == "common" and name == "plane_overload_loop":
        return name
    if kind == "gui" and name == "missile_launch":
        if "event:/aircraft/gui/alarm_launch_detected" not in links:
            raise ValueError("Unexpected RWR event")
        return name
    if kind == "gui" and name == "obj_complete":
        if "event:/aircraft/gui/enemy_destr_by_plane" not in links:
            raise ValueError("Mismatched aircraft destruction event")
        return name
    if kind == "guns" and re.fullmatch(r"missile_start_(light|interior)-00[1-6]", name):
        return name
    return None


# flight-audio.py assembles the stereo cabin transients before Vorbis encoding.
CABIN_SAMPLES = {
    f"gsh_30_1_{stage}interior-{i:03d}"
    for stage in ("first_", "", "last_") for i in range(1, 4 if stage else 7)
}


def flare_audio(root, events):
    import imageio_ffmpeg, subprocess

    cmd = [imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-loglevel", "error", "-y"]
    with wave.open(str(DOC / "flares.wav"), "wb") as demo:
        demo.setparams((2, 2, 48000, 0, "NONE", ""))
        for key, (_, layer, offset, attack, tail) in FLARES.items():
            entries = []
            far = key == "flare_far"
            for i in range(1, 4 if far else 5):
                src = WORK / f"{layer}-{offset+i:03d}.wav"
                target = root / "sounds" / f"wt_{key}_{i}.ogg"
                if far:
                    inputs = ["-i", str(src), "-af", f"volume={tail}"]
                else:
                    inputs = ["-i", str(WORK / f"flare-{i:03d}.wav"), "-i", str(src),
                        "-filter_complex", f"[0:a]volume={attack}[a];[1:a]aresample=48000,volume={tail}[b];"
                        "[a][b]amix=inputs=2:duration=longest:normalize=0"]
                subprocess.run(cmd + inputs + ["-ar", "48000", "-ac", "1" if far else "2",
                    "-c:a", "libvorbis", "-q:a", "6", str(target)], check=True)
                item = {"name": "block_thunder:" + target.stem, "preload": True}
                if far:
                    item["attenuation_distance"] = 1024
                entries.append(item)
                if i==1:
                    demo.writeframes(subprocess.check_output(cmd + ["-i", str(target), "-ac","2","-f","s16le","pipe:1"]))
                    demo.writeframes(bytes(96000))
            events[key] = {"sounds": entries}


def chaff_audio(root, events):
    import imageio_ffmpeg, subprocess, array

    cmd = [imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-loglevel", "error", "-y"]
    events["chaff_inside"] = {"sounds": [{"name": "block_thunder:flare_inside", "type": "event"}]}
    with wave.open(str(DOC / "chaff.wav"), "wb") as demo:
        demo.setparams((2, 2, 48000, 0, "NONE", ""))
        for key, layers in CHAFF.items():
            far = key == "chaff_far"
            entries = []
            for i in range(1, 4 if far else 5):
                args, buses = [], []
                for j, (sample, gain) in enumerate(layers):
                    args += ["-i", str(WORK / f"{sample}-{i:03d}.wav")]
                    layout = "mono" if far else "stereo"
                    buses.append(f"[{j}:a]aresample=48000,aformat=channel_layouts={layout},volume={gain}[v{j}]")
                inputs = "".join(f"[v{j}]" for j in range(len(layers)))
                buses.append(inputs + f"amix=inputs={len(layers)}:duration=longest:normalize=0")
                target = root / "sounds" / f"wt_{key}_{i}.ogg"
                subprocess.run(cmd + args + ["-filter_complex", ";".join(buses),
                    "-c:a", "libvorbis", "-q:a", "6", str(target)], check=True)
                item = {"name": "block_thunder:" + target.stem, "preload": True}
                if far:
                    item["attenuation_distance"] = 1024
                entries.append(item)
                pcm = array.array("f", subprocess.check_output(cmd + ["-i", str(target), "-f", "f32le", "pipe:1"]))
                peak = max(map(abs, pcm))
                print(target.name, "peak", round(peak, 3))
                if not .25 < peak < .99:
                    raise ValueError((key, i, peak))
                if i == 1:
                    for voice in ([target, root / "sounds/wt_flare_inside_1.ogg"] if key == "chaff_outside" else [target]):
                        demo.writeframes(subprocess.check_output(cmd + ["-i", str(voice), "-ac","2","-f","s16le","pipe:1"]))
                        demo.writeframes(bytes(96000))
            events[key] = {"sounds": entries}


def convert():
    import imageio_ffmpeg, subprocess

    root = ROOT / "local-assets/assets/block_thunder"
    path = root / "sounds.json"
    events = json.loads(path.read_text(encoding="utf8"))
    keys = {
        "missile_launch": ["missile_start_light-%03d" % i for i in (3, 1, 2)],
        "missile_interior": ["missile_start_interior-%03d" % i for i in range(1, 7)],
        "overload": ["plane_overload_loop"],
        "aircraft_destroyed": ["obj_complete"],
        **{name: [name] for name in VWS},
        **{key:[sample] for key,(sample,_) in AIRBRAKE.items()},
        **{event:[name] for event,name in RWR.items()},
    }
    for event, variants in keys.items():
        entries = []
        for variant in variants:
            src = WORK / (variant + ".wav")
            target = root / "sounds" / ("wt_" + variant + ".ogg")
            cmd = [
                imageio_ffmpeg.get_ffmpeg_exe(),
                "-nostdin",
                "-loglevel",
                "error",
                "-y",
                "-i",
                str(src),
            ]
            if event == "missile_launch":
                cmd += ["-ac", "1"]
            if event in AIRBRAKE:
                cmd += ["-af", f"volume={AIRBRAKE[event][1]}"]
            if event in VWS:
                # Keep the stereo image and original pitch. Leave headroom for the RWR.
                cmd += ["-af", "volume=1.8"]
            if event in RWR:
                # 4950 frames / 11000 Hz. Preserve the entire two-tone cycle.
                if event=="rwr_lock":
                    cmd += ["-af","aloop=loop=7:size=4950"]
                cmd += ["-ar","48000"]
            subprocess.run(
                cmd + ["-c:a", "libvorbis", "-q:a", "6", str(target)], check=True
            )
            item = {"name": "block_thunder:" + target.stem}
            if event in VWS or event in RWR or event in AIRBRAKE:
                item["preload"] = True
            if event == "missile_launch":
                item["attenuation_distance"] = 112
            entries.append(item)
        events[event] = {"sounds": entries}
    flare_audio(root, events)
    chaff_audio(root, events)
    events.pop("bomb_release", None)
    path.write_text(json.dumps(events, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sound", type=Path)
    args = parser.parse_args()
    samples = ["missile_sonic_boom-002","missile_sonic_boom-003"]
    samples += ["rocket_fly_by-001","rocket_fly_by-002","sonic_boom_far-002"]
    samples += [f"flare-{i:03d}" for i in range(1, 5)]
    samples += [f"{layer}-{i:03d}" for layer in ("pyropatron","rustle") for i in range(1,5)]
    for key, (_, layer, offset, _, _) in FLARES.items():
        samples += [f"{layer}-{i+offset:03d}" for i in range(1, 4 if key=="flare_far" else 5)]
    extract(args.sound.resolve(), select, samples + list(ENGINE_SAMPLES) + list(VWS) + list(RWR.values()) + [sample for sample,_ in AIRBRAKE.values()])
    convert()
    import contact_audio
    contact_audio.extract(args.sound.resolve())
    contact_audio.convert()
