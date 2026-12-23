"""يولّد نسخ أيقونة MM Lens الثلاث: رأس صقر آلي من الجانب، فضي وأسود، وعين عدسة كهرمانية."""
from pathlib import Path
K="#0A0B0D"; D="#22262C"; D2="#3A4049"; S="#6E7884"; M="#A3ADB8"; L="#D3DAE1"; W="#FAFCFE"
def p(d,f,w=13): return f'<path d="{d}" fill="{f}" stroke="{K}" stroke-width="{w}" stroke-linejoin="round" stroke-linecap="round"/>'
def h(d,f): return f'<path d="{d}" fill="{f}"/>'
def lens(x,y,r):
    c=lambda q,f:f'<circle cx="{x}" cy="{y}" r="{r*q:.1f}" fill="{f}"/>'
    a=lambda q,f:f'<path d="M{x-r*q:.1f} {y} A{r*q:.1f} {r*q:.1f} 0 0 0 {x+r*q:.1f} {y} Z" fill="{f}"/>'
    return (c(1.16,K)+c(1,L)+a(1,S)+c(.80,K)+c(.70,"#FFB300")+a(.70,"#E07A00")+c(.47,K)+c(.37,"#7A3A00")+c(.25,K)
      +f'<circle cx="{x+r*.27:.1f}" cy="{y+r*.02:.1f}" r="{r*.13:.1f}" fill="#FFF6DC"/>')
def rivet(x,y): return f'<circle cx="{x}" cy="{y}" r="9" fill="{W}" stroke="{K}" stroke-width="6"/>'

def falcon(brow, brow_hi, beak_hook, r, view, rv=(66,214)):
    hook,tip=beak_hook
    o=[h("M-200 -200H800V800H-200Z",D)]
    # صفائح الجناح خلف الرأس
    for i in range(6):
        x=330+i*75; o.append(p(f"M{x} -120 L{x+150} -120 L{x+40} 640 L{x-120} 640 Z",D2 if i%2 else D,10))
    # الرأس
    o.append(p("M-120 -120 L250 -120 C330 -20 385 70 405 150 L352 332 L318 400 C300 440 292 520 300 640 L-120 640 Z",M))
    o.append(h("M-112 -112 L246 -112 C318 -20 368 60 390 132 L250 60 L-112 40 Z",L))
    o.append(h("M40 -112 L190 -112 C250 -40 290 10 318 62 L262 34 Z",W))
    # صفيحة الخد والقفا
    o.append(p("M-120 150 L95 175 L118 262 L60 640 L-120 640 Z",L))
    o.append(h("M-112 330 L104 345 L62 633 L-112 633 Z",M))
    # شارب الصقر الأسود
    o.append(p("M178 300 L322 318 L318 400 C300 440 292 520 300 640 L112 640 C150 520 176 420 178 300 Z",D))
    o.append(h("M196 330 L222 333 C214 440 190 540 164 632 L128 632 C164 520 192 430 196 330 Z",D2))
    # المنقار السفلي
    o.append(p("M300 330 L395 338 C430 345 446 360 448 378 C425 408 380 418 325 412 Z",S))
    # المنقار العلوي
    o.append(p(f"M396 138 {hook} C{tip[0]-6} {tip[1]-42} 446 338 398 336 L306 334 L340 236 Z",L))
    o.append(h(f"M352 250 L400 262 C450 275 490 290 {tip[0]-2} {tip[1]-34} C466 348 444 330 398 328 L318 326 Z",S))
    o.append(p(f"M396 138 {hook} C{tip[0]-6} {tip[1]-42} 446 338 398 336 L306 334 L340 236 Z","none"))
    o.append(h("M404 152 C446 160 474 186 490 222 L472 214 C452 190 430 178 402 174 Z",W))
    o.append(p("M396 138 C420 190 408 270 372 334",'none',11))
    o.append(p("M426 226 L456 238 L430 246 Z",K,8))
    # محجر العين والعدسة
    o.append(h("M96 168 L372 226 L334 306 C290 350 180 350 128 286 Z",K))
    o.append(lens(236,238,r))
    o.append(p(brow,L,14)); o.append(h(brow_hi,W))
    o.append(rivet(*rv)); 
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{view}" width="512" height="512">'+''.join(o)+'</svg>'

HOOK=("C452 142 508 196 512 290 C513 330 502 362 488 392",(488,392))
LONG=("C462 136 520 190 524 300 C525 350 512 390 494 424",(494,424))
V={
 # أ: متوازنة — العين وبداية المنقار
 "a":falcon("M20 92 L236 104 L408 214 L384 256 L300 218 L92 168 Z","M40 104 L232 115 L350 190 L226 142 Z",HOOK,82,"22 10 466 466"),
 # ب: الأقرب — العدسة هي البطل
 "b":falcon("M40 128 L250 118 L404 226 L372 262 L262 206 L104 190 Z","M62 138 L246 129 L342 196 L250 156 Z",HOOK,90,"66 62 346 346",(100,246)),
 # ج: الأوضح كصقر — المنقار المعقوف كامل
 "c":falcon("M-20 60 L180 86 L414 222 L392 262 L286 216 L84 160 Z","M10 76 L176 98 L340 190 L190 134 Z",LONG,80,"-6 -14 548 548"),
}
for k,s in V.items(): Path(__file__).with_name(f"icon_{k}.svg").write_text(s)
