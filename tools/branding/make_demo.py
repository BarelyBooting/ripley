"""Original art: the offline demo's RIPscrip 1.54 scene (session/DemoScene.kt) and the home-screen logo.

Writes demo.rip and ripley_logo.png to the current folder.
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import make_icon as m
from PIL import Image
D='0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ'
n=lambda v:(lambda q:D[q//36]+D[q%36])(max(0,min(639,int(v))))
N=lambda *a:''.join(n(v) for v in a)
c=[]
def color(k): c.append('c'+n(k))
def fill(k,pat=1): c.append('S'+N(pat,k))
def bar(x0,y0,x1,y1): c.append('B'+N(x0,y0,x1,y1))
def poly(p): c.append('p'+n(len(p))+N(*[v for q in p for v in q]))
def oval(x,y,a,b): c.append('o'+N(x,y,a,b))
def line(x0,y0,x1,y1): c.append('L'+N(x0,y0,x1,y1))
def text(x,y,s,size=1): c.append('Y'+N(0,0,size,0)); c.append('@'+N(x,y)+s)
PAL=[0,1,33,5,4,36,52,7,56,38,62,3,2,37,20,63]
c+=['*','w0000000000','Q'+N(*PAL)]
# sky: solid bands with a checker row of the next colour between them
for i,(k,y0,y1) in enumerate([(1,0,39),(2,40,75),(3,76,107),(13,108,135),(5,136,159),(6,160,183),(9,184,215)]):
    fill(k); bar(0,y0,639,y1)
import random; random.seed(7)
fill(15)
for _ in range(34):
    x,y=random.randrange(8,630),random.randrange(4,70); bar(x,y,x+1,y)
color(10); fill(10); oval(470,186,58,42)
# mountains, far to near
color(3); fill(3); poly([(0,216),(0,176),(70,150),(130,178),(200,140),(280,186),(350,160),(420,190),(520,168),(600,192),(639,180),(639,216)])
color(2); fill(2); poly([(150,216),(300,96),(348,132),(380,120),(520,216)])
color(15); fill(15); poly([(300,96),(262,127),(284,122),(296,136),(312,120),(328,134),(334,122)])
color(1); fill(1); poly([(300,96),(334,122),(348,132),(380,120),(520,216),(390,216),(340,160),(326,133)])
color(7); fill(7); poly([(300,96),(334,122),(328,134),(312,120)])
# lake with the sun's path
fill(1); bar(0,216,639,287)
for j in range(9):
    y=219+j*8; w=52-j*3+(j%2)*10; fill([10,9,6,5][min(3,j//2)]); bar(470-w,y,470+w,y+2)
fill(2)
for j in range(16):
    x=random.randrange(0,380); y=random.randrange(222,284); bar(x,y,x+random.randrange(14,50),y+1)
# pines
def pine(x,b,h):
    color(0); fill(0); w=h*0.34
    for k in range(3):
        t=b-h+k*h*0.24; poly([(x,t),(x-w*(0.5+k*0.25),t+h*0.44),(x+w*(0.5+k*0.25),t+h*0.44)])
    bar(x-2,b-h*0.12,x+2,b)
fill(0); color(0); poly([(0,288),(0,262),(60,258),(130,270),(190,288)]); poly([(639,288),(639,256),(590,262),(540,288)])
for x,b,h in [(18,270,92),(52,268,70),(88,272,84),(122,276,56),(618,268,96),(584,274,72),(556,284,50)]: pine(x,b,h)
# logo
G={'R':m.R,'I':["####","####",".##.",".##.",".##.",".##.","####","####"],
'P':["######.","#######","##...##","##...##","#######","######.","##.....","##....."],
'l':["##"]*8,'e':[".......",".......",".#####.","##...##","#######","##.....","##...##",".#####."],
'y':[".......",".......","##...##","##...##",".######",".....##","##...##",".#####."]}
CW,CH=9,8; W='RIPley'; tot=sum(max(map(len,G[q])) for q in W)+len(W)-1
def logo(x,y,cols):
    for q in W:
        for j,row in enumerate(G[q]):
            fill(cols[j]); i=0
            while i<len(row):
                if row[i]=='#':
                    k=i
                    while k<len(row) and row[k]=='#': k+=1
                    bar(x+i*CW,y+j*CH,x+k*CW-1,y+j*CH+CH-1); i=k
                else: i+=1
        x+=(max(map(len,G[q]))+1)*CW
    return x
x0=(640-tot*CW)//2
logo(x0+5,25,[0]*8); logo(x0,20,[15,15,10,10,9,9,6,5])
# chiselled panel and buttons
def bevel(x0,y0,x1,y1,face=7):
    fill(15); bar(x0,y0,x1,y1); fill(8); bar(x0+3,y0+3,x1,y1); fill(face); bar(x0+3,y0+3,x1-3,y1-3)
bevel(0,288,639,349)
def btn(x0,x1,s):
    fill(0); bar(x0-2,300,x1+2,338); bevel(x0,302,x1,336); w=len(s)*16
    color(0); text((x0+x1-w)//2,311,s,2)
btn(16,216,'RIP 1.54'); btn(236,404,'OFFLINE'); btn(424,622,'NO MODEM')
c.append('#')
lines=[]; cur='!'
for k in c:
    if len(cur)+len(k)+1>110: lines.append(cur); cur='!'
    cur+='|'+k
lines.append(cur)
open('demo.rip','w',newline='').write('\r\n'.join(lines)+'\r\n')
# home logo: the same letters, transparent, one image pixel per art pixel
H=8; w=tot*H+6+3*H
L=Image.new('RGBA',(w,8*H+6),(0,0,0,0)); from PIL import ImageDraw; d=ImageDraw.Draw(L); cells=[]; x=0
for q in W:
    k=max(map(len,G[q])); cells+=[(j,x+i*H,j*H) for j,row in enumerate(G[q]) for i,ch in enumerate(row) if ch=='#']; x+=(k+1)*H
for j,a,b in cells: d.rectangle([a+4,b+4,a+H+3,b+H+3],fill=(85,85,85,255))
for j,a,b in cells:
    fg,bg,sh=m.ROWS[j]
    for py in range(b,b+H):
        for px in range(a,a+H): L.putpixel((px,py),tuple((fg if not sh or (px+py)%2==0 else bg)[:3])+(255,))
d.rectangle([x,7*H,x+15,8*H-1],fill=(255,255,255,255))
L.save('ripley_logo.png',optimize=True)
