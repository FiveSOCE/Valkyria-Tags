package com.mira.tags.service;

import com.mira.tags.MiraTagsPlugin;
import com.mira.tags.util.Text;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.inventory.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

public final class CustomTagCreator implements Listener {
    private final MiraTagsPlugin plugin;
    private final TagRegistry registry;
    private final LuckPermsTagService grants;
    private final Map<UUID, Draft> drafts = new ConcurrentHashMap<>();
    private final Set<UUID> waiting = ConcurrentHashMap.newKeySet();
    private static final String[] COLORS={"0","1","2","3","4","5","6","7","8","9","a","b","c","d","e","f"};
    private static final Material[] WOOL={Material.BLACK_WOOL,Material.BLUE_WOOL,Material.GREEN_WOOL,Material.CYAN_WOOL,Material.RED_WOOL,Material.PURPLE_WOOL,Material.ORANGE_WOOL,Material.LIGHT_GRAY_WOOL,Material.GRAY_WOOL,Material.BLUE_WOOL,Material.LIME_WOOL,Material.LIGHT_BLUE_WOOL,Material.RED_WOOL,Material.PINK_WOOL,Material.YELLOW_WOOL,Material.WHITE_WOOL};
    private static final int[] RGB={0x000000,0x0000aa,0x00aa00,0x00aaaa,0xaa0000,0xaa00aa,0xffaa00,0xaaaaaa,0x555555,0x5555ff,0x55ff55,0x55ffff,0xff5555,0xff55ff,0xffff55,0xffffff};
    public CustomTagCreator(MiraTagsPlugin plugin,TagRegistry registry,LuckPermsTagService grants) {this.plugin=plugin;this.registry=registry;this.grants=grants;}
    private static final class Draft {
        UUID issue; BooleanSupplier valid,consume; String name=""; int start=11,end=9,bracket=0; boolean gradient,bold,italic,underline; String hexStart,hexEnd; int input=0;
        Draft(UUID i,BooleanSupplier v,BooleanSupplier c){issue=i;valid=v;consume=c;}
    }
    private static final class Holder implements InventoryHolder {
        final UUID owner; final Draft draft; Inventory inv;
        Holder(UUID owner,Draft draft){this.owner=owner;this.draft=draft;}
        public Inventory getInventory(){return inv;}
    }
    public void begin(Player p,UUID issue,BooleanSupplier valid,BooleanSupplier consume) {
        waiting.remove(p.getUniqueId());
        Draft d=new Draft(issue,valid,consume);drafts.put(p.getUniqueId(),d);open(p,d);
    }
    private void open(Player p,Draft d){
        if(!d.valid.getAsBoolean()){cancel(p,"Voucher is no longer in your original hand.");return;}
        Holder h=new Holder(p.getUniqueId(),d);Inventory inv=Bukkit.createInventory(h,54,Text.component("&5Custom Tag Creator"));h.inv=inv;
        inv.setItem(4,item(Material.NAME_TAG,d.name.isEmpty()?"&eEnter tag text":format(d),"&7Click to enter text privately"));
        for(int i=0;i<16;i++)inv.setItem(9+i,item(WOOL[i],"&"+COLORS[i]+"Colour "+COLORS[i],"&7Left: start colour","&7Right: end colour"));
        inv.setItem(27,item(Material.PAPER,"&eCustom HEX start","&7Click, then enter #RRGGBB"));
        inv.setItem(28,item(Material.PAPER,"&eCustom HEX end","&7Click, then enter #RRGGBB"));
        inv.setItem(30,item(Material.BLAZE_POWDER,"&eGradient: "+d.gradient,"&7Click to toggle"));
        inv.setItem(31,item(Material.BOOK,"&eBold: "+d.bold,"&7Click to toggle"));
        inv.setItem(32,item(Material.FEATHER,"&eItalic: "+d.italic,"&7Click to toggle"));
        inv.setItem(33,item(Material.STRING,"&eUnderline: "+d.underline,"&7Click to toggle"));
        inv.setItem(34,item(Material.IRON_BARS,"&eBrackets: "+(d.bracket==0?"[ ]":d.bracket==1?"< >":"None"),"&7Click to cycle"));
        inv.setItem(45,item(Material.BARRIER,"&cCancel","&7Keep your voucher"));
        inv.setItem(49,item(Material.NAME_TAG,d.name.isEmpty()?"&7Preview":format(d),"&7YourName "+format(d)));
        inv.setItem(53,item(Material.EMERALD_BLOCK,"&aConfirm permanent tag","&7Consumes one voucher after creation"));
        p.openInventory(inv);
    }
    private ItemStack item(Material mat,String name,String... lore){ItemStack i=new ItemStack(mat);var m=i.getItemMeta();m.displayName(Text.component(name));m.lore(Arrays.stream(lore).map(Text::component).toList());i.setItemMeta(m);return i;}
    private String color(int rgb){String s=String.format("%06x",rgb);StringBuilder b=new StringBuilder("&x");for(char c:s.toCharArray())b.append('&').append(c);return b.toString();}
    private int rgb(String hex,int fallback){return hex==null?RGB[fallback]:Integer.parseInt(hex.substring(1),16);}
    private String format(Draft d){
        String text=(d.bracket==0?"[":d.bracket==1?"<":"")+d.name+(d.bracket==0?"]":d.bracket==1?">":"");
        String style=(d.bold?"&l":"")+(d.italic?"&o":"")+(d.underline?"&n":"");
        if(!d.gradient)return (d.hexStart==null?"&"+COLORS[d.start]:color(rgb(d.hexStart,d.start)))+style+text+"&r";
        int a=rgb(d.hexStart,d.start),b=rgb(d.hexEnd,d.end);StringBuilder out=new StringBuilder();
        for(int i=0;i<text.length();i++){double t=i/(double)Math.max(1,text.length()-1);int c=0;for(int sh:new int[]{16,8,0})c|=(int)Math.round(((a>>sh)&255)*(1-t)+((b>>sh)&255)*t)<<sh;out.append(color(c)).append(style).append(text.charAt(i));}
        return out.append("&r").toString();
    }
    @EventHandler public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Holder h))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!h.owner.equals(p.getUniqueId())||drafts.get(h.owner)!=h.draft)return;
        int s=e.getRawSlot();if(s<0||s>=54)return;Draft d=h.draft;
        if(s==45){cancel(p,"Tag creation cancelled.");p.closeInventory();return;}
        if(s==4||s==27||s==28){d.input=s;waiting.add(h.owner);p.closeInventory();p.sendMessage(Text.component(s==4?"&eEnter your tag text (2–16 letters, numbers, spaces, _ or -). Type cancel to abort.":"&eEnter a HEX colour such as #55FFFF, or cancel."));return;}
        if(s>=9&&s<25){if(e.isRightClick()){d.end=s-9;d.hexEnd=null;}else{d.start=s-9;d.hexStart=null;}}
        else if(s==30)d.gradient=!d.gradient;else if(s==31)d.bold=!d.bold;else if(s==32)d.italic=!d.italic;else if(s==33)d.underline=!d.underline;else if(s==34)d.bracket=(d.bracket+1)%3;
        else if(s==53){Bukkit.getScheduler().runTask(plugin,()->confirm(p,d));return;}else return;
        Bukkit.getScheduler().runTask(plugin,()->{if(drafts.get(h.owner)==d)open(p,d);});
    }
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Holder)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST) public void chat(AsyncChatEvent e){
        Player p=e.getPlayer();UUID id=p.getUniqueId();if(!waiting.remove(id))return;e.setCancelled(true);Draft d=drafts.get(id);if(d==null)return;
        String input=PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Bukkit.getScheduler().runTask(plugin,()->{if(drafts.get(id)!=d)return;if(input.equalsIgnoreCase("cancel")){cancel(p,"Tag creation cancelled.");return;}
            if(d.input==4){if(!acceptable(input)){p.sendMessage(Text.component("&cInvalid or prohibited tag text."));}else d.name=input;}
            else if(input.matches("#[0-9a-fA-F]{6}")){if(d.input==27)d.hexStart=input;else d.hexEnd=input;}else p.sendMessage(Text.component("&cInvalid HEX colour."));
            open(p,d);
        });
    }
    private boolean acceptable(String name){
        if(!name.matches("[A-Za-z0-9 _-]{2,16}")||name.replaceAll("[ _-]","").length()<2)return false;
        String n=name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
        List<String> blocked=new ArrayList<>(List.of("owner","admin","administrator","moderator","helper","developer","staff","operator","valkyria"));
        blocked.addAll(plugin.getConfig().getStringList("custom-tags.blacklist"));
        return blocked.stream().map(s->s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","")).filter(s->!s.isEmpty()).noneMatch(n::contains);
    }
    private void confirm(Player p,Draft d){
        if(drafts.get(p.getUniqueId())!=d)return;
        if(!d.valid.getAsBoolean()){cancel(p,"Voucher is no longer valid.");p.closeInventory();return;}
        if(!acceptable(d.name)){p.sendMessage(Text.component("&cEnter an acceptable tag name first."));return;}
        try{
            var tag=registry.createCustom(d.issue,p.getUniqueId(),d.name,format(d));
            if(!grants.grant(p.getUniqueId(),tag.id())&&!grants.owns(p,tag)){p.sendMessage(Text.component("&cCould not save permission. Your voucher remains; retry confirmation."));return;}
            if(!d.consume.getAsBoolean()){p.sendMessage(Text.component("&cCould not consume voucher. Retry with the same voucher."));return;}
            plugin.getLogger().info("Custom tag created: "+tag.id()+" owner="+p.getUniqueId()+" name="+d.name);
            drafts.remove(p.getUniqueId());waiting.remove(p.getUniqueId());p.closeInventory();p.sendMessage(Text.component("&aCustom tag unlocked! Open /tags to equip it."));
        }catch(Exception ex){p.sendMessage(Text.component("&cCould not create tag: "+ex.getMessage()));}
    }
    private void cancel(Player p,String message){drafts.remove(p.getUniqueId());waiting.remove(p.getUniqueId());p.sendMessage(Text.component("&e"+message));}
    @EventHandler public void quit(PlayerQuitEvent e){drafts.remove(e.getPlayer().getUniqueId());waiting.remove(e.getPlayer().getUniqueId());}
}
