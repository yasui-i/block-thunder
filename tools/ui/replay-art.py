"""Crop the banner and insignia from the supplied capture. No pilot identity is baked in."""
from pathlib import Path
import subprocess, sys, io
import imageio_ffmpeg
from PIL import Image, ImageFilter

def build(video):
    raw=subprocess.check_output([imageio_ffmpeg.get_ffmpeg_exe(), "-loglevel", "error",
        "-ss", "22.5", "-i", str(video), "-vf", "crop=640:356:960:43",
        "-frames:v", "1", "-f", "image2pipe", "-vcodec", "png", "-"])
    card=Image.open(io.BytesIO(raw)).convert("RGBA")
    out=Image.new("RGBA",(640,184))
    out.paste(card.crop((3,3,46,41)),(3,3))
    out.paste(card.crop((2,44,638,183)),(2,44))
    clear=card.crop((357,44,366,183)).resize((222,139)).filter(ImageFilter.GaussianBlur(4))
    out.paste(clear,(137,44))
    out.paste((0,0,0,0),(0,44,138,184))
    out.save(Path(__file__).resolve().parents[2]/"local-assets/assets/block_thunder/textures/gui/replay.png")

if __name__=="__main__":
    build(sys.argv[1])
