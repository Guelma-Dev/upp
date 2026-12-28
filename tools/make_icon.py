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
        # خلفية سوداء كاملة الحواف: قناع اللانشر هو اللي يشكل الزوايا،
        # فلا تبقى زوايا شفافة ولا يقص الشعار عند تكبير اللانشر للأيقونة القديمة.
        d.rectangle([0,0,s-1,s-1],fill=INK)
    # هندسة LogoView على شبكة 120: U من (32,28) إلى (88,28)، قوس سفلي، سمك 13، نقطة (60,58) r7
    # الشعار نفسه يشغل 57.5% من عرض الشبكة، فالمقياس السابق (0.66 adaptive
    # و1.0 legacy) خلاه ~57% من الأيقونة الظاهرة ويبان مقصوصا مع أقنعة
    # اللانشر. المقياسان هنا يخلونه ~45% من الظاهر ومتمركزا، داخل منطقة
    # الأمان (66dp من 108) بهامش واسع من كل جهة.
    scale=0.52 if adaptive_fg else 0.78
    off=(1-scale)/2
    def X(v): return (off+scale*v/120)*s
    def Y(v): return (off+scale*v/120)*s
    w=max(1,int(13/120*scale*s))
    # ساقان + قوس: نرسم قوسا سميكا ونمد الساقين
    d.line([X(32),Y(28),X(32),Y(64)],fill=BG,width=w)
    d.line([X(88),Y(28),X(88),Y(64)],fill=BG,width=w)
    # PIL يرسم سمك القوس لداخل صندوق الإحاطة، فالصندوق الأصلي خلّى القوس
    # أضيق من الساقين وظهرت درجة/قص عند الالتقاء. نوسع الصندوق بنصف السمك
    # فيصير القوس امتدادا واحدا للساقين كيما مسار LogoView.
    d.arc([X(32)-w/2,Y(36)-w/2,X(88)+w/2,Y(92)+w/2],start=0,end=180,fill=BG,width=w)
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
