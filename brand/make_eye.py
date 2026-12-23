"""أيقونة MM Lens: عين بنفسجية تعكس هندسة ميكانيكية. يولّد ثلاث نسخ SVG بمقاس 1024."""
from math import sin,cos,pi,hypot,atan2,tan
from pathlib import Path
import random
K="#07050C"
DEFS='''<defs>
<radialGradient id="iris"><stop offset="0" stop-color="#E3CCFF"/><stop offset=".3" stop-color="#A35CFF"/><stop offset=".65" stop-color="#6A1FD6"/><stop offset="1" stop-color="#22074F"/></radialGradient>
<linearGradient id="v" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#E9D8FF"/><stop offset=".45" stop-color="#9A55F5"/><stop offset="1" stop-color="#3B1080"/></linearGradient>
<linearGradient id="cyl"><stop offset="0" stop-color="#2A0B5C"/><stop offset=".3" stop-color="#C9A3FF"/><stop offset=".5" stop-color="#8A3FF0"/><stop offset="1" stop-color="#1D0742"/></linearGradient>
<linearGradient id="sil"><stop offset="0" stop-color="#5D6270"/><stop offset=".3" stop-color="#FFFFFF"/><stop offset=".55" stop-color="#AEB4C2"/><stop offset="1" stop-color="#3C404C"/></linearGradient>
<linearGradient id="plate" x1="0" y1="0" x2=".6" y2="1"><stop offset="0" stop-color="#F7F8FB"/><stop offset=".45" stop-color="#AAB0BD"/><stop offset=".55" stop-color="#7C8291"/><stop offset="1" stop-color="#3A3E4A"/></linearGradient>
<linearGradient id="dark" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3B3F4B"/><stop offset="1" stop-color="#0C0D12"/></linearGradient>
<radialGradient id="ball" cx=".35" cy=".3" r=".75"><stop offset="0" stop-color="#FFF"/><stop offset=".35" stop-color="#CFA9FF"/><stop offset="1" stop-color="#2B0A60"/></radialGradient>
<radialGradient id="sball" cx=".35" cy=".3" r=".75"><stop offset="0" stop-color="#FFF"/><stop offset=".45" stop-color="#B4BAC7"/><stop offset="1" stop-color="#2A2D36"/></radialGradient>
<radialGradient id="shade"><stop offset=".62" stop-color="#0A0218" stop-opacity="0"/><stop offset="1" stop-color="#0A0218" stop-opacity=".88"/></radialGradient>
<radialGradient id="glow"><stop offset="0" stop-color="#B26BFF" stop-opacity=".9"/><stop offset="1" stop-color="#5B1BC0" stop-opacity="0"/></radialGradient>
<linearGradient id="gl" x1="0" y1="0" x2=".5" y2="1"><stop offset="0" stop-color="#FFF" stop-opacity=".95"/><stop offset="1" stop-color="#E6D4FF" stop-opacity=".12"/></linearGradient>
</defs>'''
def C(x,y,r,f,s="none",w=0,o=1): return f'<circle cx="{x:.1f}" cy="{y:.1f}" r="{r:.1f}" fill="{f}" stroke="{s}" stroke-width="{w}" opacity="{o}"/>'
def P(d,f="none",s="none",w=0,o=1): return f'<path d="{d}" fill="{f}" stroke="{s}" stroke-width="{w}" stroke-linejoin="round" stroke-linecap="round" opacity="{o}"/>'
def R(x,y,w,h,f,s=K,sw=3,r=3): return f'<rect x="{x:.1f}" y="{y:.1f}" width="{w:.1f}" height="{h:.1f}" rx="{r}" fill="{f}" stroke="{s}" stroke-width="{sw}"/>'
def around(n,item,cx=512,cy=512,off=0): return ''.join(f'<g transform="translate({cx} {cy}) rotate({off+360*i/n:.3f})">{item}</g>' for i in range(n))
def pol(r,a): a=a*pi/180; return r*sin(a),-r*cos(a)
def seg(r1,r2,a1,a2,f,s=K,w=3):
    p=[pol(r2,a1),pol(r2,a2),pol(r1,a2),pol(r1,a1)]
    return P(f"M{p[0][0]:.1f} {p[0][1]:.1f}A{r2} {r2} 0 0 1 {p[1][0]:.1f} {p[1][1]:.1f}L{p[2][0]:.1f} {p[2][1]:.1f}A{r1} {r1} 0 0 0 {p[3][0]:.1f} {p[3][1]:.1f}Z",f,s,w)
def blade(r1,r2,step,sw):
    a,b,c,d=pol(r1,0),pol(r2,sw),pol(r2,sw+step*.8),pol(r1,step*.8); m,n=pol((r1+r2)/2,sw*.15),pol((r1+r2)/2,sw*.15+step*.8)
    return P(f"M{a[0]:.1f} {a[1]:.1f}Q{m[0]:.1f} {m[1]:.1f} {b[0]:.1f} {b[1]:.1f}L{c[0]:.1f} {c[1]:.1f}Q{n[0]:.1f} {n[1]:.1f} {d[0]:.1f} {d[1]:.1f}Z","url(#v)",K,3)
def ticks(n,r1,r2,s,w,major=5):
    return around(n,P(f"M0 {-r1}V{-r2}",s=s,w=w,o=.75))+around(n//major,P(f"M0 {-r1+6}V{-r2}",s="#FFF",w=w*1.5))
def piston(r1,r2,w,sil=False):
    g="url(#sil)" if sil else "url(#cyl)"; h=r2-r1; o=P(f"M{-w*.13:.1f} {-r1}L{-w*.2:.1f} {-(r1+h*.5):.1f}H{w*.2:.1f}L{w*.13:.1f} {-r1}Z","url(#sil)",K,3)
    o+=R(-w*.4,-(r1+h*.62),w*.8,h*.2,"url(#sil)")+P(f"M{-w*.4:.1f} {-(r1+h*.55):.1f}H{w*.4:.1f}",s=K,w=3)
    o+=R(-w/2,-r2,w,h*.44,g)
    for i in range(4): o+=R(-w*.6,-r2+h*(.05+.1*i),w*1.2,h*.05,g,K,2,2)
    return o+C(0,-r1,w*.17,"url(#sball)",K,3)
def pupil(r,cx=512,cy=512):
    o=C(cx,cy,r,K,"#D9BCFF",4)
    o+=around(8,P(f"M0 {-r*.97:.1f}L{r*.62:.1f} {-r*.35:.1f}L{r*.3:.1f} {-r*.42:.1f}Z","#1A0A33","#6C33C4",2.5),cx,cy)
    o+=C(cx,cy,r*.44,"#030206","#A35CFF",3)+C(cx,cy,r*.3,"url(#glow)")
    return o
def glare(cx,cy,R0):
    a=lambda q,t:(cx+R0*q*sin(t*pi/180),cy-R0*q*cos(t*pi/180))
    def patch(q1,q2,t1,t2):
        p=[a(q2,t1),a(q2,t2),a(q1,t2),a(q1,t1)]
        return P(f"M{p[0][0]:.0f} {p[0][1]:.0f}A{R0*q2:.0f} {R0*q2:.0f} 0 0 1 {p[1][0]:.0f} {p[1][1]:.0f}L{p[2][0]:.0f} {p[2][1]:.0f}A{R0*q1:.0f} {R0*q1:.0f} 0 0 0 {p[3][0]:.0f} {p[3][1]:.0f}Z","url(#gl)")
    return patch(.62,.86,-58,-34)+patch(.62,.86,-31,-14)
def wrap(b): return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="1024" height="1024">{DEFS}{b}</svg>'
def bolt(x,y,r=15): return C(x,y,r,"url(#sball)",K,4)+P(f"M{x-r*.5} {y-r*.35}L{x+r*.5} {y+r*.35}",s=K,w=4)

# ١: القزحية كاملة — محرك توربيني
def one():
    o='<rect width="1024" height="1024" fill="url(#dark)"/>'
    o+=around(16,seg(520,760,1,21.5,"url(#plate)",K,7),off=11)+C(512,512,522,K)
    o+=around(48,seg(478,512,.6,6.9,"url(#dark)","#6F7685",2))+ticks(120,474,456,"#C9A3FF",3)
    o+=C(512,512,452,"url(#iris)",K,6)
    o+=around(32,blade(330,446,11.25,15))+C(512,512,330,"none","#E9D8FF",5)
    o+=C(512,512,326,K)+around(30,C(0,-303,24,"url(#ball)",K,3))+C(512,512,278,"#1A0638","#C9A3FF",4)
    o+=around(12,piston(172,274,42))+around(12,P("M0 -190L0 -262",s="#A35CFF",w=5)+C(0,-262,8,"#E9D8FF"),off=15)
    o+=C(512,512,174,"url(#v)",K,5)+around(24,seg(150,170,1,12,"url(#dark)","#C9A3FF",2))+pupil(146)
    return wrap(o+C(512,512,456,"url(#shade)")+glare(512,512,440))

# ٢: عين كاملة بأجفان معدنية — محرك نجمي ينعكس فيها
def two():
    eye="M20 560C170 300 350 190 540 190C740 190 890 330 1004 520C890 740 730 850 530 850C330 850 150 740 20 560Z"
    o='<rect width="1024" height="1024" fill="url(#dark)"/>'
    for a,b in ((0,230),(230,470),(470,720),(720,1024)):
        o+=P(f"M{a} -10H{b}L{b*.8+110:.0f} 300L{a*.8+110:.0f} 300Z","url(#plate)",K,9)+P(f"M{a} 1034H{b}L{b*.8+110:.0f} 740L{a*.8+110:.0f} 740Z","url(#dark)","#6F7685",5)
    o+=P(eye,K,K,64)+P(eye,"#15101F","url(#sil)",12)
    o+=f'<clipPath id="e"><path d="{eye}"/></clipPath><g clip-path="url(#e)">'
    o+=around(40,P("M0 -372L0 -560",s="#4A2C80",w=5)+C(0,-420,7,"#8A6BC0"),520,512)
    o+=C(520,512,366,K)+ticks(96,360,340,"#C9A3FF",3).replace("translate(512","translate(520")+C(520,512,336,"url(#iris)",K,5)
    o+=around(36,seg(306,332,.8,9.2,"#C79BFF",K,2),520,512)
    o+=C(520,512,302,"url(#iris)","#E9D8FF",5)
    o+=around(9,seg(262,298,14,26,"url(#v)",K,3)+seg(222,256,16,24,"url(#dark)","#A35CFF",2),520,512)
    o+=around(9,piston(118,298,62,True),520,512)
    o+=C(520,512,130,"url(#v)",K,5)+around(18,C(0,-117,8.5,"url(#sball)",K,2),520,512)+pupil(102,520,512)
    o+=C(520,512,400,"url(#shade)")+glare(520,512,330)
    o+=P("M20 560C170 300 350 190 540 190C740 190 890 330 1004 520C890 380 740 270 540 270C350 270 170 370 20 560Z",K,o=.5)+'</g>'
    for x,y in((70,60),(290,60),(520,60),(780,60),(960,60),(70,964),(290,964),(520,964),(780,964),(960,964)): o+=bolt(x,y,17)
    return wrap(o)

# ٣: كرة زجاجية — مصنع آلي ينعكس بانحناء
def three():
    R0=470
    def wp(x,y):                              # تحويل عين السمكة
        d=hypot(x,y); q=R0*sin(min(d/620,pi/2)) if d else 0
        return (512+x/d*q,512+y/d*q) if d else (512,512)
    def poly(pts,f,s=K,w=3,close=True,o=1):
        out=[]
        n=len(pts)
        for i in range(n if close else n-1):
            (a,b),(c,d)=pts[i],pts[(i+1)%n]; k=max(1,int(hypot(c-a,d-b)//22))
            out+=[wp(a+(c-a)*j/k,b+(d-b)*j/k) for j in range(k)]
        if not close: out.append(wp(*pts[-1]))
        return P("M"+"L".join(f"{x:.1f} {y:.1f}" for x,y in out)+("Z" if close else ""),f,s,w,o)
    def box(x,y,w,h,f,s=K,sw=3): return poly([(x,y),(x+w,y),(x+w,y+h),(x,y+h)],f,s,sw)
    def circ(x,y,r,f,s=K,sw=3): return poly([(x+r*sin(t*pi/14),y-r*cos(t*pi/14)) for t in range(28)],f,s,sw)
    def arm(x,sg,f1):
        a=[(x,560),(x+sg*50,250),(x+sg*250,90),(x+sg*330,250)]; o=''
        for (p,q),w in zip(zip(a,a[1:]),(46,38,28)):
            t=atan2(q[1]-p[1],q[0]-p[0]); nx,ny=-sin(t)*w,cos(t)*w; nq=.72
            o+=poly([(p[0]+nx,p[1]+ny),(q[0]+nx*nq,q[1]+ny*nq),(q[0]-nx*nq,q[1]-ny*nq),(p[0]-nx,p[1]-ny)],f1,K,5)
            o+=poly([(p[0]-nx*.3,p[1]-ny*.3),(q[0]-nx*.25,q[1]-ny*.25)],"none","#F3E8FF",5,False)
        for (q,r) in zip(a,(62,50,42,30)): o+=circ(*q,r,"url(#sil)",K,5)+circ(*q,r*.5,"#3B1080",K,4)
        x3,y3=a[3]; return o+poly([(x3-30,y3+10),(x3-44,y3+80),(x3-16,y3+110),(x3-22,y3+70),(x3-8,y3+24)],"url(#sil)",K,4)+poly([(x3+30,y3+10),(x3+44,y3+80),(x3+16,y3+110),(x3+22,y3+70),(x3+8,y3+24)],"url(#sil)",K,4)
    o='<rect width="1024" height="1024" fill="url(#dark)"/>'+around(12,seg(505,760,1,28.5,"url(#plate)",K,8))
    o+=C(512,512,510,K)+around(60,seg(484,504,.6,5.2,"url(#v)",K,2))+C(512,512,474,"url(#iris)")
    # السقف: جسور ومواسير
    for y in range(-900,-260,90): o+=poly([(-900,y),(900,y)],"none","#1D0742",26,False)+poly([(-900,y-7),(900,y-7)],"none","#B27CFF",6,False)
    for x in range(-840,900,120):
        o+=poly([(x,-900),(x,-300)],"none","#2A0B5C",15,False)
        for y in range(-900,-300,90): o+=poly([(x,y),(x+120,y+90)],"none","#8A3FF0",4,False)
    # الجدار: مكابس وأنابيب
    for i,x in enumerate(range(-880,880,110)):
        o+=box(x,-290,96,560,"#250A52","#7C3AED",3)+box(x+22,-270,52,190,"url(#cyl)")
        for k in range(6): o+=box(x+12,-262+k*30,72,12,"url(#v)",K,2)
        d=(i*53)%90; o+=box(x+38,-80,20,130+d,"url(#sil)")+box(x+20,40+d,56,44,"url(#v)")+circ(x+48,130+d*.8,24,"url(#sball)")
    # الأرضية: عمود مرفقي ومحامل
    o+=box(-900,270,1800,640,"#14042C","#B27CFF",4)
    for x in range(-900,900,75): o+=poly([(x*.55,270),(x*1.6,900)],"none","#6A1FD6",4,False)
    for y in(330,410,520,660): o+=poly([(-900,y),(900,y)],"none","#6A1FD6",4,False)
    o+=arm(-560,1,"url(#v)")+arm(560,-1,"url(#v)")
    o+=box(-900,470,1800,38,"url(#sil)",K,4)
    for x in range(-780,800,130): o+=box(x-34,410,68,158,"url(#plate)",K,4)+circ(x,489,26,"url(#ball)",K,4)
    o+=C(512,512,118,K,"#D9BCFF",5)+around(24,seg(120,142,1.5,12.5,"url(#sil)",K,2))+pupil(112)
    return wrap(o+C(512,512,476,"url(#shade)")+glare(512,512,462))
for n,f in(("1",one),("2",two),("3",three)): Path(__file__).with_name(f"eye_{n}.svg").write_text(f())
