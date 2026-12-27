#!/usr/bin/env python3
"""أيقونة UPP: U عريض ونقطة (شعار 1) مرسومة بمتجهات ثم مصغرة من 4x — بلا بكسلات."""
from PIL import Image, ImageDraw
import os
INK=(20,19,17,255); BG=(240,239,234,255); BEIGE=(236,233,226,255)
SS=4
def draw(size, adaptive_fg=False):
    s=size*SS
    img=Image.new("RGBA",(s,s),(0,0,0,0))
    d=ImageDraw.Draw(img)
    if not adaptive_fg:
        r=int(s*30/120)
        d.rounded_rectangle([0,0,s-1,s-1],radius=r,fill=INK)
    # هندسة LogoView على شبكة 120: U من (32,28) إلى (88,28)، قوس سفلي، سمك 13، نقطة (60,58) r7
    # adaptive: المحتوى داخل منطقة الأمان 66% الوسطى
    scale=0.66 if adaptive_fg else 1.0
    off=(1-scale)/2
    def X(v): return (off+scale*v/120)*s
    def Y(v): return (off+scale*v/120)*s
    w=max(1,int(13/120*scale*s))
    # ساقان + قوس: نرسم قوسا سميكا ونمد الساقين
    d.line([X(32),Y(28),X(32),Y(64)],fill=BG,width=w)
    d.line([X(88),Y(28),X(88),Y(64)],fill=BG,width=w)
    d.arc([X(32),Y(36),X(88),Y(92)],start=0,end=180,fill=BG,width=w)
    for cx,cy in [(32,28),(88,28)]:
        r=w/2; d.ellipse([X(cx)-r,Y(cy)-r,X(cx)+r,Y(cy)+r],fill=BG)
    r=7/120*scale*s
    d.ellipse([X(60)-r,Y(58)-r,X(60)+r,Y(58)+r],fill=BEIGE)
    return img.resize((size,size),Image.LANCZOS)
base=os.path.join(os.path.dirname(__file__),"..","android","res")
for name,size in [("mipmap-mdpi",48),("mipmap-hdpi",72),("mipmap-xhdpi",96),
                  ("mipmap-xxhdpi",144),("mipmap-xxxhdpi",192)]:
    p=os.path.join(base,name); os.makedirs(p,exist_ok=True)
    draw(size).save(os.path.join(p,"ic_launcher.png"))
    draw(size).save(os.path.join(p,"ic_launcher_round.png"))
    print(name,size)
# مقدمة adaptive لكل كثافة (108dp)
for name,size in [("mipmap-mdpi",108),("mipmap-hdpi",162),("mipmap-xhdpi",216),
                  ("mipmap-xxhdpi",324),("mipmap-xxxhdpi",432)]:
    draw(size,True).save(os.path.join(base,name,"ic_launcher_foreground.png"))
