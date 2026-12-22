import dev.turbolauncher.pocketui.PocketMoves; import net.minecraft.entity.EquipmentSlot; import net.minecraft.item.ItemStack; import net.minecraft.screen.*; import net.minecraft.screen.slot.*; import net.minecraft.entity.player.*;
public class Sim {
 static class P extends PlayerEntity{} static PlayerScreenHandler h; static P p;
 static ItemStack s(String id,int c){return new ItemStack(id,c,64,EquipmentSlot.MAIN);} static ItemStack a(String id,EquipmentSlot e){return new ItemStack(id,1,e==EquipmentSlot.OFF?1:1,e);}
 /* правила обычного клика игры */
 static class IM extends net.minecraft.client.network.ClientPlayerInteractionManager{ int n; public void clickCreativeStack(ItemStack x,int i){n++;}
  public void clickSlot(int id,int i,int b,SlotActionType t,PlayerEntity pl){ n++; Slot q=h.getSlot(i); ItemStack in=q.st,c=h.cur; if(t==SlotActionType.QUICK_MOVE){return0();return;}
   if(in.isEmpty()){ if(!c.isEmpty()&&q.canInsert(c)){int k=Math.min(b==0?c.c:1,q.getMaxItemCount(c));q.st=c.copyWithCount(k);h.cur=c.c-k>0?c.copyWithCount(c.c-k):ItemStack.EMPTY;} }
   else if(c.isEmpty()){int k=b==0?in.c:(in.c+1)/2;h.cur=in.copyWithCount(k);q.st=in.c-k>0?in.copyWithCount(in.c-k):ItemStack.EMPTY;}
   else if(q.canInsert(c)){ if(in.id.equals(c.id)){int k=Math.min(c.c,q.getMaxItemCount(c)-in.c);q.st=in.copyWithCount(in.c+k);h.cur=c.c-k>0?c.copyWithCount(c.c-k):ItemStack.EMPTY;} else if(c.c<=q.getMaxItemCount(c)){q.st=c;h.cur=in;} } } void return0(){} }
 static IM im; static PocketMoves m;
 static void reset(){p=new P();h=new PlayerScreenHandler();p.playerScreenHandler=h;im=new IM();m=new PocketMoves(p,im);for(int i=0;i<46;i++){final int j=i;Slot q=new Slot(i<5?new net.minecraft.inventory.Inventory(){}:p.inv,i,0,0){public boolean canInsert(ItemStack x){return j==0?false:j>=5&&j<=8?x.kind.isArmorSlot()&&8-x.kind.getEntitySlotId()==j:true;}public int getMaxItemCount(ItemStack x){return j>=5&&j<=8?1:x.m;}};q.id=i;h.slots.add(q);}}
 static void put(int i,ItemStack x){h.getSlot(i).st=x;} static String at(int i){ItemStack x=h.getSlot(i).st;return x.isEmpty()?"-":x.id+x.c;} static int ok;
 static void eq(Object e,Object g){if(!e.equals(g))throw new AssertionError("ждали "+e+", вышло "+g);ok++;}
 static int total(){int n=h.cur.c;for(Slot q:h.slots)n+=q.st.c;return n;}
 static boolean mv(int a,int b,boolean half){int t=total();boolean r=m.move(h,h.getSlot(a),h.getSlot(b),half);eq(t,total());eq(true,h.cur.isEmpty());return r;}
 public static void main(String[] z){
  reset();put(9,s("dirt",64));eq(true,mv(9,20,false));eq("-dirt64",at(9)+at(20));
  put(21,s("stone",10));eq(true,mv(20,21,false));eq("stone10dirt64",at(20)+at(21));
  put(22,s("dirt",30));eq(true,mv(21,22,false));eq("dirt30dirt64",at(21)+at(22));eq(false,mv(21,22,false));
  put(25,s("egg",9));eq(true,mv(25,26,true));eq("egg4egg5",at(25)+at(26));eq(false,mv(25,20,true));
  put(30,a("helm",EquipmentSlot.HEAD));eq(false,mv(30,6,false));eq(false,mv(20,5,false));eq(true,m.doubleTap(h,h.getSlot(30)));eq("helm1",at(5));
  put(31,a("gold",EquipmentSlot.HEAD));m.doubleTap(h,h.getSlot(31));eq("gold1helm1",at(5)+at(31));
  put(32,a("shield",EquipmentSlot.OFF));m.doubleTap(h,h.getSlot(32));eq("shield1",at(45));
  put(40,s("coal",5));m.doubleTap(h,h.getSlot(40));eq("coal5",at(9));eq(false,m.doubleTap(h,h.getSlot(9)));
  put(0,s("dirt",4));eq(false,mv(0,20,false));eq(true,mv(0,21,false));eq("dirt34",at(21));
  put(0,s("dirt",4));put(33,s("dirt",62));eq(true,mv(0,33,false));eq("dirt64",at(33));eq("dirt36",at(21));
  reset();eq(36,m.creativeToHotbar(s("a",64)));eq(37,m.creativeToHotbar(s("b",64)));eq(36,m.creativeToHotbar(s("a",64)));for(int i=0;i<7;i++)m.creativeToHotbar(s("c"+i,64));p.inv.selectedSlot=4;eq(40,m.creativeToHotbar(s("z",64)));
  eq(true,m.creativeMove(36,37,false));eq("b64a64",at(36)+at(37));eq(true,m.creativeMove(36,10,true));eq("b32b32",at(36)+at(10));eq(9,m.creativeDoubleTap(37));eq("a64",at(9));put(38,a("boots",EquipmentSlot.FEET));eq(8,m.creativeDoubleTap(38));eq(false,m.creativePut(s("a",1),5));
  System.out.println("проверок пройдено: "+ok);}
}
