"""Generate an original 30-second diagnostic for the TV guide. Requires Pillow and FFmpeg.
Run from the repository root. Pass --verify to check the existing MP4 without rewriting it.
"""
import argparse
from array import array
from functools import lru_cache
from pathlib import Path
import json
import math
import struct
import subprocess
import sys
import tempfile
import wave
from PIL import Image,ImageDraw,ImageFont

RATE=48000
FPS=60
SECONDS=30
MINT='#8cf2cf'
WHITE='#f6faf8'
MUTED='#a7c0be'
DARK='#071a20'

@lru_cache(None)
def font(size,weight):
    for name in (['segoeuib.ttf','DejaVuSans-Bold.ttf'] if weight else ['segoeui.ttf','DejaVuSans.ttf']):
        try:return ImageFont.truetype(name,size)
        except OSError:pass
    raise RuntimeError('Provide Segoe UI or DejaVu Sans')

def label(d,point,text,size,fill=WHITE,weight=True,anchor='lm'):
    d.text(point,text,font=font(size,weight),fill=fill,anchor=anchor)

def dial():
    bg=Image.new('RGB',(1280,720),DARK)
    d=ImageDraw.Draw(bg)
    for y in range(720):
        v=1-y/720
        d.line((0,y,1280,y),(7+round(8*v),23+round(25*v),29+round(22*v)))
    for x in (66,97):
        d.rounded_rectangle((x,55,x+15,100),4,fill=MINT)
        d.ellipse((x+5,87,x+10,92),fill=DARK)
        d.rounded_rectangle((x+4,62,x+11,64),1,fill=DARK)
    d.rectangle((80,72,98,82),fill=MINT)
    label(d,(129,77),'Hostia',37)
    label(d,(269,78),'Cast',34,MUTED,False)
    label(d,(1215,77),'AUDIO SYNC     /     60 FPS',22,MINT,True,'rm')
    d.line((65,136,1215,136),'#365459',2)
    label(d,(640,212),'Listen for the click',52,WHITE,True,'mm')
    label(d,(640,270),'It should sound as the dot crosses the centre.',29,MUTED,False,'mm')
    for i in range(-10,11):
        x=640+54*i
        if i%2==0:
            label(d,(x,357),'0' if i==0 else f'{i*50:+d}',23,MINT if i==0 else WHITE,True,'mm')
        height=27 if i%2==0 else 15
        d.line((x,449-height,x,449+height),'#658684' if i%2==0 else '#3f6061',3)
    d.line((100,449,1180,449),'#5d8181',3)
    d.rounded_rectangle((637,385,643,514),3,fill=MINT)
    label(d,(100,548),'Sound early',27,MUTED)
    label(d,(640,548),'In sync',27,MINT,True,'mm')
    label(d,(1180,548),'Sound late',27,MUTED,True,'rm')
    d.line((65,602,1215,602),'#365459',2)
    label(d,(65,652),'Each small mark is 50 ms',24,MUTED,False)
    return bg

def clicks(path):
    # A short, windowed test pulse starts at 1, 3, 5 … seconds.
    pulse=bytearray()
    for n in range(1440):
        envelope=math.sin(math.pi*n/1439)**2
        pulse.extend(struct.pack('<h',round(9000*envelope*math.sin(2*math.pi*880*n/RATE))))
    block=bytes(2*RATE)+pulse+bytes(2*RATE-len(pulse))
    with wave.open(str(path),'wb') as audio:
        audio.setparams((1,2,RATE,0,'NONE','NONE'))
        audio.writeframes(block*(SECONDS//2))

def make():
    with tempfile.TemporaryDirectory() as tmp:
        sound=Path(tmp)/'sync.wav'
        clicks(sound)
        cmd=['ffmpeg','-loglevel','error','-nostdin','-y','-f','rawvideo','-pix_fmt','rgb24',
             '-s','1280x720','-r',str(FPS),'-i','pipe:0','-i',str(sound),
             '-c:v','libx264','-crf','19','-preset','fast','-threads','3','-g',str(2*FPS),
             '-pix_fmt','yuv420p','-c:a','aac','-b:a','96k','-movflags','+faststart','docs/tv/sync.mp4']
        bg=dial()
        with subprocess.Popen(cmd,stdin=subprocess.PIPE) as p:
            for n in range(FPS*SECONDS):
                offset=n%(2*FPS)-FPS
                frame=bg.copy()
                d=ImageDraw.Draw(frame)
                x=640+offset*18
                if abs(offset)<=30:
                    if 0<=offset<9:
                        r=30+offset*3
                        d.ellipse((640-r,449-r,640+r,449+r),outline=MINT,width=4)
                    d.ellipse((x-18,431,x+18,467),fill=WHITE if offset else MINT,outline=DARK,width=3)
                label(d,(1215,652),f'Check  {1+n//(2*FPS):02d}  /  15',24,WHITE,True,'rm')
                p.stdin.write(frame.tobytes())
            p.stdin.close()
            if p.wait():raise RuntimeError('FFmpeg failed')

def verify():
    video='docs/tv/sync.mp4'
    meta=json.loads(subprocess.check_output(['ffprobe','-v','error','-show_streams','-of','json',video]))
    picture,= [s for s in meta['streams'] if s['codec_type']=='video']
    audio,= [s for s in meta['streams'] if s['codec_type']=='audio']
    if (picture['codec_name'],picture['pix_fmt'],picture['width'],picture['height'],
        picture['avg_frame_rate'],int(picture['nb_frames']))!=('h264','yuv420p',1280,720,f'{FPS}/1',FPS*SECONDS):
        raise ValueError('Expected 30 seconds of 720p60 H.264 video')
    if (audio['codec_name'],int(audio['sample_rate']),audio['channels'])!=('aac',RATE,1):
        raise ValueError('Expected 48 kHz mono AAC')
    def decode(*options):
        return subprocess.check_output(['ffmpeg','-v','error','-nostdin','-threads','2','-i',video,*options,'pipe:1'])
    # At the centre crossing the dot is mint on both sides of the thin stationary line.
    # Read the decoded presentation timeline, including any codec priming or initial delay.
    pixels=decode('-an','-vf',f'fps={FPS}:start_time=0,crop=24:2:628:448','-pix_fmt','rgb24','-f','rawvideo')
    stride=24*2*3
    def mint(i):
        r,g,b=pixels[i:i+3]
        return 100<r<180 and g>207 and b>165
    crossings=[i//stride for i in range(0,len(pixels),stride) if mint(i+3) and mint(i+63)]
    expected=list(range(1,SECONDS,2))
    if len(pixels)!=stride*FPS*SECONDS or crossings!=[t*FPS for t in expected]:
        raise ValueError(f'Unexpected dot crossings at frames {crossings}')
    pcm=array('h',decode('-vn','-af',f'aresample={RATE}:first_pts=0','-f','s16le'))
    if sys.byteorder!='little':
        pcm.byteswap()
    # Only count the start of each windowed pulse, not every high sample in it.
    step=RATE//1000
    active=[i//step for i in range(0,len(pcm),step) if max(map(abs,pcm[i:i+step]))>500]
    starts=[t for i,t in enumerate(active) if i==0 or t-active[i-1]>5]
    if len(starts)!=len(crossings) or any(abs(t-frame*1000/FPS)>1000/FPS for t,frame in zip(starts,crossings)):
        raise ValueError(f'Unexpected click starts in ms {starts}')
    print(f'Checked {len(crossings)} crossings and clicks over {len(pixels)//stride} frames. '
          f'Maximum audible onset offset {max(abs(t-frame*1000/FPS) for t,frame in zip(starts,crossings)):.0f} ms.')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify',action='store_true')
    if parser.parse_args().verify:
        verify()
    else:
        make()
