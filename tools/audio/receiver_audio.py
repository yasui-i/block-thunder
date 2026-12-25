"""Import receiver audio only from the user's local aircraft GUI library."""
import json, subprocess, sys, wave
from pathlib import Path

import banks
import imageio_ffmpeg

# (airframe, event suffix, sample prefix). The J-15T shares the J-15 family receiver.
SYSTEMS = {
    "j10c": ("kj8602", "j10"), "j15t": ("j15d", "j15"),
    "j16": ("krkz2200", "j16"), "su30sm2": ("l150", "l150"),
    "f16c": ("alr_69", "f16"), "f15ex": ("an_alr_56", "f15"),
    "rafale": ("spectra", "rafale"), "typhoon": ("praetorian", "ef2000"),
}
def samples():
    for jet,(system,prefix) in SYSTEMS.items():
        for kind,suffix in (("scan","contact"),("special","special_contact"),("lock","radar_lock"),("incoming","missile_launch")):
            if kind=="scan":
                if jet in ("j10c","f16c"): suffix+="_oneshot"
                if jet=="rafale": suffix="radar_contact"
            if kind=="special" and jet=="rafale": suffix="radar_special_contact"
            yield jet+"_rwr_"+kind,prefix+"_"+suffix,"event:/aircraft/gui/alarm_radar_"+system

def build(sound):
    banks.KIND=("gui",)
    banks.DOC=banks.WORK/"receivers"
    routes={sample:(key,path) for key,sample,path in samples()}
    def select(kind,name,links):
        if name in routes and routes[name][1] in links:
            return routes[name][0]
    banks.extract(sound,select,[key for key,_,_ in samples()])
    root=banks.ROOT/"local-assets/assets/block_thunder"
    file=root/"sounds.json"
    events=json.loads(file.read_text("utf8"))
    for key,sample,path in samples():
        src=banks.WORK/(key+".wav")
        with wave.open(str(src)) as wav:
            print(key,sample,round(wav.getnframes()/wav.getframerate(),3))
        stem="wt_"+sample
        subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),"-nostdin","-loglevel","error","-y",
            "-i",str(src),"-c:a","libvorbis","-q:a","6",str(root/"sounds"/(stem+".ogg"))],check=True)
        events[key]={"sounds":[{"name":"block_thunder:"+stem,"preload":True}]}
    file.write_text(json.dumps(events,indent=2)+"\n","utf8")
if __name__=="__main__":
    build(Path(sys.argv[1]).resolve())
