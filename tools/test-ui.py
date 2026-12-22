"""Проходит по экрану лаунчера как пользователь. Снимки: .tools/out/ui.png. Нужны pip-пакеты playwright и pillow."""
import subprocess,sys,json,pathlib
from playwright.sync_api import sync_playwright
ROOT=pathlib.Path(__file__).resolve().parent.parent; OUT=ROOT/'.tools/out'; D=OUT/'hroot'
h=subprocess.Popen(['bash',str(ROOT/'tools/run-ui.sh'),str(D)],stdout=subprocess.PIPE,text=True)
for line in h.stdout:
    if 'ready' in line: break
else: sys.exit('Сервер не запустился')
SH="""window.TurboNative={call:async(id,m,a)=>{if(m==='login'){window.__acc='Steve_TM';turboReply(id,true,'null');turboResume();return}
const r=await fetch('/call',{method:'POST',body:m+'\\n'+a});let t=await r.text();if(m==='state'&&r.ok){const o=JSON.parse(t);o.account=window.__acc||null;o.version='0.1.0';t=JSON.stringify(o)}turboReply(id,r.ok,t)}}"""
try:
  with sync_playwright() as p:
    b=p.chromium.launch(); g=b.new_page(viewport={'width':390,'height':780}); err=[]; g.on('pageerror',lambda e:err.append(str(e))); g.add_init_script(SH)
    g.goto('http://127.0.0.1:8799/'); n=0
    def sh(w=700):
        global n; g.wait_for_timeout(w); g.screenshot(path=str(OUT/f'a{n}.png')); n+=1
    sh(900); g.click('[data-a=make]'); g.wait_for_selector('text=Lithium',timeout=9000); sh(900); print(g.inner_text('#binfo'))
    g.click('#go'); print(g.inner_text('#dlg h2')); g.click('#dlg [data-a=acc]'); g.wait_for_timeout(500); 
    if g.locator('#dlg[open]').count(): g.click('#dlg [data-a=close]')
    g.click('#go'); print(g.inner_text('#dlg h2')); g.click('[data-a=uiset][data-i="1"]'); g.wait_for_timeout(900)
    c=json.loads((D/'controls.json').read_text()); print('play ok', c['controls']['pad'], len(c['controls']['keys']), len(c['controls']['icons'])); print(g.inner_text('#binfo'))
    g.click('#bStore'); g.wait_for_selector('text=Zoomify'); sh(); g.click('[data-a=get][data-i="0"]'); g.wait_for_timeout(1200); print(g.inner_text('#toast'))
    g.click('[data-a=get][data-i="0"]'); g.wait_for_selector('#dlg[open]'); print(g.inner_text('#dlg')); g.click('[data-a=close]')
    (D/'latestlog.txt').write_text("- Mod 'Zoomify' (zoomify) 2 requires any version of fabric-language-kotlin, which is missing!\nJava Exit code: 1")
    g.click('#bHome'); g.reload(); g.wait_for_selector('#dlg[open]'); sh(); g.click('[data-a=fixoff]'); g.wait_for_timeout(900); print('zoomify вкл:',g.get_attribute('[role=switch][aria-label=Zoomify]','aria-checked'))
    g.click('[data-i=snaps]'); sh(); g.click('[data-a=undo] >> nth=0'); g.click('[data-a=undo2]'); g.wait_for_timeout(900); g.click('[data-i=mods]'); print('после возврата:',g.get_attribute('[role=switch][aria-label=Zoomify]','aria-checked'))
    g.click('#bStore'); g.click('[data-a=kind][data-i="1"]'); g.wait_for_timeout(600); g.click('[data-a=get][data-i="1"]'); g.wait_for_timeout(1800); print(g.inner_text('#bname'),'|',g.inner_text('#toast')); sh()
    g.click('[data-i=look]'); g.fill('#bn','Новая'); g.wait_for_timeout(900); g.click('#rail .set'); sh(); g.reload(); g.wait_for_timeout(900); print(g.inner_text('#bname'), g.locator('#rail [data-a=build]').count())
    g.click('[data-i=look]'); g.click('[data-a=drop]'); g.click('[data-a=drop2]'); g.wait_for_timeout(700); print(g.locator('#rail [data-a=build]').count(), 'back', g.evaluate('turboBack()'), err)
    b.close()
finally: h.kill(); h.wait()
from PIL import Image
o=Image.new('RGB',(390*4,1560))
for i in range(n): o.paste(Image.open(OUT/f'a{i}.png'),(390*(i%4),780*(i//4)))
o.save(OUT/'ui.png')
if err: sys.exit('Ошибки на странице: '+str(err))
