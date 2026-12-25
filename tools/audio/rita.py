"""Import Rita and Betty events only from the supplied aircraft GUI bank."""
from pathlib import Path
import banks, argparse, json, wave, math, subprocess
import imageio_ffmpeg

def import_voices(sound, language):
    banks.KIND = ('gui',)
    banks.DOC = banks.WORK / language
    # Some Chinese events do not have an exact Russian counterpart.
    mapping = {n:n for n in banks.VWS if n not in ('vws_warning','vws_dangerous_vibration')}
    mapping['vws_dangerous_vibration']='vws_critical_engine_vibration'
    if language=='betty': mapping={n:n for n in banks.VWS}
    def select(kind,name,links):
        for key, event in mapping.items():
            if name == event and 'event:/aircraft/gui/vws/'+language+'/'+event in links:
                return language+'_'+key
    banks.extract(sound.resolve(), select, [language+'_'+k for k in mapping])
    root=banks.ROOT / 'local-assets/assets/block_thunder'
    manifest=root/'sounds.json'
    events=json.loads(manifest.read_text(encoding='utf8'))
    ticks={}
    for key in mapping:
        src=banks.WORK/(language+'_'+key+'.wav')
        with wave.open(str(src)) as wav:
            ticks[key]=math.ceil(20*wav.getnframes()/wav.getframerate())
        stem='wt_'+language+'_'+key
        subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-nostdin','-loglevel','error','-y',
            '-i',str(src),'-c:a','libvorbis','-q:a','6',str(root/'sounds'/(stem+'.ogg'))],check=True)
        events['vws_'+language+'_'+key[4:]]={'sounds':[{'name':'block_thunder:'+stem,'preload':True}]}
    manifest.write_text(json.dumps(events,indent=2)+'\n',encoding='utf8')
    print(ticks)
    (banks.DOC/'duration.json').write_text(json.dumps(ticks),encoding='utf8')

if __name__=='__main__':
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('sound',type=Path)
    cli.add_argument('--language',choices=['rita','betty'],default='rita')
    args=cli.parse_args()
    import_voices(args.sound,args.language)
