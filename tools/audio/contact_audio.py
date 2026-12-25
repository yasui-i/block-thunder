"""Render the supplied aircraft effects and ground-contact recordings for Block Thunder."""
import argparse
import csv
import json
from pathlib import Path
import subprocess
import wave

import imageio_ffmpeg
import numpy as np
import banks

WORK = banks.ROOT / ".study" / "contact43"
ROOT = banks.ROOT / "local-assets/assets/block_thunder"
EVENTS = {
    "effects/wreck_explosion",
    "effects/wreck_explosion_cockpit",
    "effects/enemy_explosion",
    "effects/ground_collision",
    "effects/wreck_scrape",
    "effects/tire_screech",
    "effects/wheel_drift",
    "common/vibration_jet_land_cockpit",
    "common/vibration_land_camera",
    "explosions/misl_explosion_small",
    "explosions/misl_explosion_mid",
    "explosions/misl_explosion_ground",
    "explosions/explosion_air",
    "explosions/parts_explosion",
    "explosions/parts_explosion_cockpit",
    "explosions/plane_explosion_water",
    "explosions/plane_explosion_water_cockpit",
    "effects/water_collision",
}
RATE = 48000
FF = [imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-loglevel", "error", "-y"]


def extract(folder):
    def select(kind, name, links):
        if any("event:/aircraft/" + path in links for path in EVENTS):
            # The two banks share water_collision. Keep the dedicated effects versions.
            if kind == "common" and name.startswith("water_collision"):
                return None
            return name
    banks.extract(folder, select, kinds=("common", "effects"), dest=WORK, catalog=None)


def variants():
    # Each mix uses a single OpenAL voice. The different layer counts rotate
    # independently, so even the shortest playlist contributes every take.
    for i in range(1, 8):
        yield "aircraft_explosion", 6144, [
            (f"plane_explosion_{1+(i-1)%3}", .54), ("plane_explosion", .38),
            (f"plane_explosion_add_{1+(i-1)%5}", .56), (f"explosive_glass_layer_{i:02}", .95)]
    for i in range(1, 4):
        yield "aircraft_far", 6144, [(f"plane_explosion_{i}_far", .6)]
        yield "ground_crash", 6144, [(f"wreck_explosion_{i:02}", .80), (f"plane_explosion_{i}", .42)]
        yield "wreck_impact", 1200, [(f"wreck_explosion_{i:02}", .75)]
        yield "belly_scrape", 180, [(f"plane_scrape_loop_{i}", .65)]
        yield "water_entry", 320, [(f"water_collision_{i}", 1.20)]
    for i in range(1, 9):
        yield "cockpit_explosion", 0, [
            (f"plane_explosion_{1+(i-1)%3}", .48), ("plane_explosion", .31),
            (f"suspension_2_skew_hard-{i:03}", .32)]
        yield "parts_explosion", 1800, [(f"plane_expl_damage_exterior-{i:03}", .61)]
        yield "parts_cockpit", 0, [(f"plane_expl_damage_cockpit-{i:03}", .67)]
    for i in range(1, 5):
        yield "parts_far", 1800, [(f"body_small_far-{i:03}", .48)]
        yield "water_crash", 6144, [(f"aa_explosion_{i+6:02}_s", .44),
            (f"water_close-{i:03}", .76), (f"metal_debris_small-{i:03}", .24)]
        yield "water_cockpit", 0, [(f"plane_explosion_{1+(i-1)%3}", .42),
            (f"water_close-{i:03}", .64), (f"metal_debris_small-{i:03}", .25)]
    for i in range(1, 7):
        yield "water_far", 6144, [(f"heavy_explosion_attack_2-{i:03}_far", .53),
            (f"water_far-{1+(i-1)%4:03}", .68)]
        for event, size, count, attack in (("missile_explosion","small",5,.27),
                ("missile_mid","mid",5,.34), ("missile_ground","big",4,.41)):
            yield event, 4096, [(f"aa_explosion_{i:02}", .46), (f"slow_attack_{size}-{1+(i-1)%count:03}", attack)]
    for i in range(1, 11):
        yield "air_intercept", 4096, [(f"explosion_air_close-{i:03}", .61)]
        yield "intercept_far", 4096, [(f"explosion_air_far-{i:03}", .51)]

    for i in range(1, 3):
        yield "touchdown", 240, [(f"chasis_soft-{i:03}", .46), (f"squeak_{i:02}", .50)]
        yield "wheel_roll", 180, [(f"vibration_on_landing_camera_{i:02}", (.67,1.08)[i-1])]
        yield "wheel_cockpit", 0, [(f"vibration_on_landing_cockpit_{i:02}_v02", (.61, .87)[i-1]),
            ("tank_rumble", .12), (f"chasis_hard-{i:03}", .14)]
    for i in range(1, 5):
        yield "touchdown_hard", 320, [(f"chasis_hit-{i:03}", .53),
            (f"chasis_soft-{1+(i-1)%2:03}", .30), (f"squeak_{i:02}", .63)]
        yield "belly_contact", 320, [(f"chasis_hit-{i:03}", .45),
            (f"metal_debris_small-{i:03}", .41)]
    yield "roll_grass", 180, [("landing_grass_cockpit", 1.7), ("vibration_on_landing_camera_02", .59)]
    yield "roll_snow", 180, [("landing_snow_cockpit", 2.0), ("vibration_on_landing_camera_02", .31)]
    yield "water_slide", 180, [("hydroplane_move", .48)]
    yield "skid_start", 180, [("squeak_start", .97)]
    yield "skid_end", 180, [("squeak_end", .97)]
    yield "skid_loop", 180, [(f"squeak_{i:02}", .95) for i in (1, 3, 2, 4)]


LOOPS = {"wheel_roll","wheel_cockpit","belly_scrape","roll_grass","roll_snow","water_slide","skid_loop"}


def decode(path, channels):
    data = subprocess.check_output(FF + ["-i", str(path), "-ar", str(RATE),
        "-ac", str(channels), "-f", "f32le", "pipe:1"])
    return np.frombuffer(data, "<f4").reshape(-1, channels)


def join(a, b, n):
    t = np.linspace(0, np.pi/2, n)[:, None]
    return np.vstack((a[:-n], a[-n:]*np.cos(t) + b[:n]*np.sin(t), b[n:]))


def render(event, layers, channels):
    sounds = [decode(WORK / (name + ".wav"), channels) * gain for name, gain in layers]
    if event == "skid_loop":
        mix = sounds[0]
        for sound in sounds[1:]:
            mix = join(mix, sound, RATE//5)
    else:
        mix = np.zeros((max(map(len, sounds)), channels))
        for s in sounds:
            if event in LOOPS and len(s) < len(mix):
                n = RATE//8
                s = join(s, s[:n], n)[n:]
                s = np.tile(s, (1+len(mix)//len(s), 1))[:len(mix)]
            mix[:len(s)] += s
    if event in LOOPS:
        n = RATE//5
        mix = join(mix, mix[:n], n)[n:]
    else:
        mix[:48] *= np.linspace(0,1,48)[:,None]
        mix[-960:] *= np.linspace(1,0,960)[:,None]
    return mix * min(1, .82 / np.max(np.abs(mix)))


def convert():
    config = ROOT / "sounds.json"
    events = json.loads(config.read_text(encoding="utf8"))
    counts, rows, demo = {}, [], {}
    used = set()
    for event, radius, layers in variants():
        used.update(name for name, gain in layers)
        index = counts[event] = counts.get(event, 0) + 1
        if index == 1:
            events[event] = {"sounds":[]}
        key = "wt_" + event + ("" if index == 1 else f"_{index}")
        target = ROOT / "sounds" / (key + ".ogg")
        channels = 1 if radius else 2
        mix = render(event, layers, channels)
        subprocess.run(FF + ["-f","f32le","-ar",str(RATE),"-ac",str(channels),"-i","pipe:0",
            "-c:a","libvorbis","-q:a","6",str(target)], input=mix.astype("<f4").tobytes(), check=True)
        encoded = decode(target, channels)
        peak = float(np.max(np.abs(encoded)))
        assert .04 < peak < .99 and abs(len(encoded)-len(mix)) <= 256, (event, peak, len(encoded), len(mix))
        if event in LOOPS:
            assert np.max(abs(encoded[0]-encoded[-1])) < .16, (key, encoded[0], encoded[-1])
        if index == 1:
            demo[event] = encoded.mean(axis=1)
        entry = {"name":"block_thunder:" + key}
        if radius:
            entry["attenuation_distance"] = radius
        if event in LOOPS or index == 1:
            entry["preload"] = True
        events[event]["sounds"].append(entry)
        rows.append([event, key, channels, radius, round(len(encoded)/RATE,3), round(peak,4),
            " | ".join(f"{s} x {g}" for s,g in layers)])
    assert used == {p.stem for p in WORK.glob("*.wav")}, used.symmetric_difference(p.stem for p in WORK.glob("*.wav"))
    config.write_bytes((json.dumps(events, indent=2) + "\n").encode())
    with (banks.DOC/"contact-0143.csv").open("w", newline="", encoding="utf-8-sig") as out:
        writer = csv.writer(out)
        writer.writerow(["Event","File","Channels","Range","Duration","Peak","Source layers"])
        writer.writerows(rows)
    print(len(used), "recordings,", len(rows), "mixes,", len(counts), "events", counts)
    preview(demo)
    perspectives()


def perspectives():
    """Compare the same airframe from the cabin, a nearby observer, and afar."""
    with wave.open(str(banks.DOC / "aircraft-0143.wav"), "wb") as out:
        out.setparams((2,2,RATE,0,"NONE",""))
        for key, gain in (("cockpit_explosion",1), ("aircraft_explosion",.82), ("aircraft_far",.69)):
            clip = decode(ROOT / "sounds" / f"wt_{key}.ogg", 2) * gain
            clip = clip[:6*RATE]
            clip[-RATE//4:] *= np.linspace(1,0,RATE//4)[:,None]
            out.writeframes((clip * 32767).astype("<i2").tobytes())
            if len(clip)<6*RATE:
                out.writeframes(bytes((6*RATE-len(clip))*4))


def preview(demo):
    # Offline audition of the encoded assets. Keep a common gain across all sections.
    sections = [
        (7, [("touchdown",0,.72),("wheel_roll",.10,.45),("skid_start",1.75,.43),
             ("skid_loop",2.25,.42),("skid_end",4.35,.39)]),
        (5, [("belly_contact",0,.84),("belly_scrape",.03,.57)]),
        (4, [("missile_mid",0,.73),("parts_cockpit",.11,.58)]),
        (7, [("cockpit_explosion",0,1)]),
        (6, [("aircraft_far",0,.73)]),
        (7, [("ground_crash",0,.9),("belly_scrape",.35,.30)]),
        (5, [("water_crash",0,.9)])]
    with wave.open(str(banks.DOC / "contact-0143.wav"), "wb") as out:
        out.setparams((1,2,RATE,0,"NONE",""))
        for duration, voices in sections:
            mix = np.zeros(RATE * duration)
            for name, start, gain in voices:
                offset = round(start * RATE)
                src = demo[name][:len(mix)-offset] * gain
                if name in LOOPS:
                    src[:2400] *= np.linspace(0,1,2400)
                    src[-RATE:] *= np.linspace(1,0,RATE)
                mix[offset:offset+len(src)] += src
            mix[-4800:] *= np.linspace(1,0,4800)
            assert np.max(abs(mix)) < 1
            out.writeframes((mix * 32767).astype("<i2").tobytes())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sound", type=Path)
    extract(parser.parse_args().sound.resolve())
    convert()
