"""يصدّر الأيقونة المعتمدة (العين ١) لأحجام Android والمتجر. يحتاج node وplaywright."""
import subprocess,json,re
from pathlib import Path
H=Path(__file__).parent; RES=H.parent/"app/src/main/res"
art=(H/"eye_1.svg").read_text()
# الأيقونة التكيّفية: الرسم في منتصف ٧٢ من ١٠٨، والصفائح المعدنية تمتد للحواف
wide=art.replace('viewBox="0 0 1024 1024"','viewBox="-256 -256 1536 1536"',1).replace('<rect width="1024" height="1024"','<rect x="-256" y="-256" width="1536" height="1536"',1)
from make_eye import around,blade,C,P,piston
mono='<svg xmlns="http://www.w3.org/2000/svg" viewBox="-256 -256 1536 1536">'+C(512,512,430,"none","#000",38)+around(16,P("M0 -285Q70 -330 60 -400",s="#000",w=30))+C(512,512,235,"none","#000",34)+around(8,P("M0 -150V-215",s="#000",w=34))+C(512,512,105,"#000")+'</svg>'
jobs=[]
for d,k in dict(mdpi=1,hdpi=1.5,xhdpi=2,xxhdpi=3,xxxhdpi=4).items():
    (RES/f"mipmap-{d}").mkdir(exist_ok=True)
    jobs+=[(wide,int(108*k),str(RES/f"mipmap-{d}/ic_launcher_foreground.png")),(mono,int(108*k),str(RES/f"mipmap-{d}/ic_launcher_monochrome.png"))]
(RES/"drawable-nodpi").mkdir(exist_ok=True); (H.parent/"store").mkdir(exist_ok=True)
jobs+=[(art,512,str(RES/"drawable-nodpi/logo.png")),(art,512,str(H.parent/"store/icon_512.png"))]
js="""const {chromium}=require('playwright');(async()=>{const J=JSON.parse(require('fs').readFileSync(0));const b=await chromium.launch();const p=await b.newPage();
for(const [svg,n,out] of J){await p.setViewportSize({width:n,height:n});await p.setContent(`<style>body{margin:0}svg{display:block;width:${n}px;height:${n}px}</style>`+svg);await p.screenshot({path:out,omitBackground:true})}await b.close()})()"""
subprocess.run(["node","-e",js],input=json.dumps(jobs).encode(),check=True)
