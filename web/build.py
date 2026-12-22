"""Собирает экран приложения из утверждённого макета и native.js."""
import pathlib, re, sys
here = pathlib.Path(__file__).parent
s = (here / 'page.html').read_text()

def r(old, new, n=1):
    global s
    if s.count(old) != n:
        sys.exit(f'Макет изменился, не найдено ({s.count(old)}): {old[:80]}')
    s = s.replace(old, new)

s = re.sub(r'<meta name="claude:search".*?>\n', '', s, count=1)
r('<title>Макет TurboLauncher</title>', '<title>TurboLauncher</title>')
s, n = re.subn(r'<link rel="stylesheet" href="https://fonts.googleapis.com[^>]*>', '<link rel="stylesheet" href="font.css">', s)
assert n == 1
r('</style></head>', '''#job.wait{animation:pulse 1s ease-in-out infinite alternate}@keyframes pulse{from{opacity:.25}}#go.small{font-size:13px;line-height:1.15;padding:0 8px}.ic img{width:100%;height:100%;border-radius:inherit;image-rendering:pixelated;object-fit:cover}
</style></head>''')
r("const S={view:", "const NAT=window.TurboNative;\nconst S={view:")
r("B=()=>S.builds[S.cur];", "EMPTY={n:'TurboLauncher',l:'',mods:[],snaps:[],t:'#74b65a',s:'#8a6242',pic:''},B=()=>S.builds[S.cur]||EMPTY;")
r("JSON.stringify({v:3,builds:S.builds,", "JSON.stringify({v:3,builds:NAT?S.builds.map(({id,n,t,s,pic,let:l,th})=>({id,n,t,s,pic,let:l,th})):S.builds,")
r("${IC[m[0]]?ico(IC[m[0]]):esc(m[0][0])}", "${m.icon?`<img src=\"${esc(m.icon)}\" alt=\"\" loading=\"lazy\">`:IC[m[0]]?ico(IC[m[0]]):esc(m[0][0]||'?')}")
r("n=b.mods.filter(m=>m[3]).length;", "n=NAT?b.count:b.mods.filter(m=>m[3]).length;")
r("`1.21.1, ${b.l}${n?', модов: '+n:''}`", "b.id?`${b.gv}, ${b.l}${n?', модов: '+n:''}`:'Создайте первую сборку, чтобы начать'")
r("function hits(){", "function hits(){if(NAT)return nhits();")
r("b.mods.length?b.mods.map((m,i)=>row(m,`<button class=\"sw\" role=\"switch\" data-a=\"mod\" data-i=\"${i}\" aria-checked=\"${!!m[3]}\" aria-label=\"${esc(m[0])}\"></button>`)).join('')",
  "b.mods.length?b.mods.map((m,i)=>row(m,`<button class=\"sw\" role=\"switch\" data-a=\"mod\" data-i=\"${i}\" aria-checked=\"${!!m[3]}\" aria-label=\"${esc(m[0])}\"></button>`).replace('<div><h3>',`<div data-a=\"modinfo\" data-i=\"${i}\"><h3>`)).join('')")
r("Показать, как выглядит ошибка", "Разобрать последнюю ошибку")
r("['Память','2,4 ГБ'],['Рендерер','MobileGlues']", "['Память',((S.heap||0)/1024).toFixed(1).replace('.',',')+' ГБ'],['Рендерер',b.renderer||'—']")
r("Пример для телефона с 6 ГБ памяти. В приложении значения считаются по вашему телефону.", "${S.tight?'Сейчас свободной памяти мало, поэтому игре выделено меньше. Закройте другие приложения.':'Память посчитана по вашему телефону.'}")
r("<h3>Аккаунт Microsoft</h3><p class=\"dim\">Нужен для входа в Minecraft Java</p>", "<h3>${S.account?esc(S.account):'Аккаунт Microsoft'}</h3><p class=\"dim\">${S.account?'Вы вошли в Minecraft Java':'Нужен для входа в Minecraft Java'}</p>")
r('data-a="acc">Войти</button></div>${[[', 'data-a="acc">${S.account?\'Сменить\':\'Войти\'}</button></div><div class="row"><div><h3>Настройки движка</h3><p class="dim">Java, драйверы и всё остальное</p></div><button class="pill" data-a="engine">Открыть</button></div>${[[')
r("].map(([a,c],i)=>`<div class=\"row\"><div><h3>${a}</h3>", "].map(([a,c],i)=>i===0||i===2?'':`<div class=\"row\"><div><h3>${a}</h3>")
r("Это макет: сборки, моды и загрузки здесь показаны для примера. ", "TurboLauncher ${esc(S.version||'')} работает на движке Amethyst (LGPL-3.0). Это не официальный продукт Minecraft, он не связан с Mojang и Microsoft. ")
r("data-a=\"reset\">${S.scope?'Вернуть обычный вид':'Убрать тему сборки'}</button>`", "data-a=\"reset\">${S.scope?'Вернуть обычный вид':'Убрать тему сборки'}</button>${!S.scope&&b.id?'<button class=\"pill\" data-a=\"drop\">Удалить сборку</button>':''}`")
r("if(i==='bn'){B().n=v.trim()||'Без имени';", "if(i==='bn'){B().n=v.trim()||'Без имени';clearTimeout(window.bnT);window.bnT=setTimeout(()=>N('update',{build:B().id,name:B().n}).catch(fail),600);")
r("canPocket=b=>b.l==='Fabric'", "canPocket=b=>!!b.pocket")
r("Пока работает только со сборками Fabric.", "Работает только с Fabric 1.21 и 1.21.1.")
r("$('go').onclick=()=>B().ui==null?askUi():play();", "$('go').onclick=()=>window.turboPlay();")
native = (here / 'native.js').read_text()
end = "draw();\n}\n</script></body></html>"
assert s.rstrip().endswith(end)
s = s.rstrip()[:-len(end)] + native + "\n" + end + "\n"
out = here.parent / 'app-overlay/assets/turbo'
(out / 'index.html').write_text(s)
