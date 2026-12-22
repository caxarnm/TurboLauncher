import org.objectweb.asm.*; import org.objectweb.asm.commons.*; import java.nio.file.*; import java.util.*; import java.util.regex.*;
public class Remap {
 static Map<String,String> cls=new HashMap<>(),inter=new HashMap<>(); static Map<String,List<String[]>> mem=new HashMap<>(); static Map<String,List<String>> sup=new HashMap<>(); static Set<String> bad=new TreeSet<>(); static int hit;
 public static void main(String[] a)throws Exception{
  try(var st=Files.walk(Path.of(a[0]))){for(Path f:(Iterable<Path>)st.filter(x->x.toString().endsWith(".mapping"))::iterator){Deque<String[]> s=new ArrayDeque<>();for(String l:Files.readAllLines(f)){int d=0;while(d<l.length()&&l.charAt(d)=='\t')d++;String[] t=l.trim().split(" ");
   if(t[0].equals("CLASS")){while(s.size()>d)s.pop();String i=t[1],n=t.length>2?t[2]:t[1];if(d>0){i=s.peek()[0]+"$"+i;n=s.peek()[1]+"$"+n;}s.push(new String[]{i,n});cls.put(n,i);inter.put(i,n);}
   else if(t[0].equals("METHOD")||t[0].equals("FIELD")){while(s.size()>d)s.pop();if(t.length==4)mem.computeIfAbsent(s.peek()[1],k->new ArrayList<>()).add(new String[]{t[2],t[3],t[1]});}}}}
  for(String dir:new String[]{a[1],a[2]})try(var st=Files.walk(Path.of(dir))){for(Path f:(Iterable<Path>)st.filter(x->x.toString().endsWith(".class"))::iterator){ClassReader r=new ClassReader(Files.readAllBytes(f));List<String> p=new ArrayList<>(Arrays.asList(r.getInterfaces()));if(r.getSuperName()!=null)p.add(r.getSuperName());sup.put(r.getClassName(),p);}}
  sup.get("dev/turbolauncher/pocketui/mixin/HandledScreenMixin").add(0,"net/minecraft/client/gui/screen/ingame/HandledScreen");
  try(var st=Files.walk(Path.of(a[2]))){for(Path f:(Iterable<Path>)st.filter(x->x.toString().endsWith(".class"))::iterator){ClassReader r=new ClassReader(Files.readAllBytes(f));String tgt=f.toString().contains("HandledScreenMixin")?"net/minecraft/client/gui/screen/ingame/HandledScreen":f.toString().contains("InGameHudMixin")?"net/minecraft/client/gui/hud/InGameHud":f.toString().contains("CreativeScreenAcc")?"net/minecraft/client/gui/screen/ingame/CreativeInventoryScreen":"net/minecraft/client/gui/screen/ingame/CreativeInventoryScreen$CreativeSlot";
   ann=f.toString().contains("mixin");ClassWriter w=new ClassWriter(0);r.accept(new ClassRemapper(w,new M(tgt)),0);Path o=Path.of(a[3]).resolve(Path.of(a[2]).relativize(f));Files.createDirectories(o.getParent());Files.write(o,w.toByteArray());}}
  if(!bad.isEmpty()){System.out.println("НЕ НАЙДЕНО: "+bad);System.exit(1);}System.out.println("имён сверено: "+hit);}
 static class M extends Remapper{String tgt;M(String t){tgt=t;}
  public String map(String n){if(!n.startsWith("net/minecraft"))return n;String i=cls.get(n);if(i==null){bad.add(n);return n;}return i;}
  String find(String o,String n,String d){for(String[] m:mem.getOrDefault(o,List.of()))if(m[0].equals(n)&&(d==null||m[1].equals(mapAny(d))))return m[2]+(d==null?" "+m[1]:"");for(String p:sup.getOrDefault(o,List.of())){String r=find(p,n,d);if(r!=null)return r;}return null;}
  String mapAny(String d){return d.startsWith("(")?mapMethodDesc(d):mapDesc(d);}
  String f(String o,String n,String d){String r=find(o,n,d);if(r!=null){hit++;return r;}if(o.startsWith("net/minecraft")&&!n.startsWith("<")&&!Set.of("values","valueOf","size","get","iterator","contains").contains(n))bad.add(o+"."+n+d);return n;}
  public String mapMethodName(String o,String n,String d){return n.startsWith("<")||n.startsWith("pocketui$")?n:f(o,n,d);}
  public String mapFieldName(String o,String n,String d){return n.startsWith("pocketui$")?n:f(o,n,d);}
  public Object mapValue(Object v){if(v instanceof String s&&ann){if(s.startsWith("net.minecraft."))return map(s.replace('.','/')).replace('/','.');Matcher m=Pattern.compile("^([a-zA-Z]+)(\\(.*)?$").matcher(s);if(!m.matches()||s.equals(s.toUpperCase()))return s;String r=find(tgt,m.group(1),m.group(2));if(r==null){bad.add("строка "+s);return s;}hit++;if(m.group(2)!=null)return r+mapMethodDesc(m.group(2));String[] q=r.split(" ");return q[1].startsWith("(")?q[0]+q[1]:q[0];}return super.mapValue(v);}}
 static boolean ann=true;
}
