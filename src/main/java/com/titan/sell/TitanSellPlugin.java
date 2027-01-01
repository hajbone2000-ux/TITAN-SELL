package com.titan.sell;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.text.DecimalFormat;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class TitanSellPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<Material, Double> prices = new EnumMap<>(Material.class);
    private final Map<String, Map<Integer, Double>> enchantPrices = new HashMap<>();
    private final Set<UUID> pendingConfirm = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingHand = ConcurrentHashMap.newKeySet();
    private NamespacedKey actionKey;
    private Object economy;
    private Method depositMethod;
    private String symbol;

    @Override public void onEnable() {
        saveDefaultConfig(); saveResourceIfMissing("prices.yml"); saveResourceIfMissing("enchantments.yml");
        saveResourceIfMissing("messages.yml"); saveResourceIfMissing("gui.yml");
        actionKey = new NamespacedKey(this, "gui_action");
        loadPrices(); loadEnchantPrices(); symbol = getConfig().getString("currency-symbol", "$" );
        if (getCommand("sell") != null) { getCommand("sell").setExecutor(this); getCommand("sell").setTabCompleter(this); }
        if (getCommand("worth") != null) { getCommand("worth").setExecutor(this); getCommand("worth").setTabCompleter(this); }
        Bukkit.getPluginManager().registerEvents(this, this); hookEconomy();
        getLogger().info("TITAN SELL enabled. Materials priced: " + prices.size());
    }

    private void saveResourceIfMissing(String name) { if (!Files.exists(getDataFolder().toPath().resolve(name))) saveResource(name, false); }
    private void loadPrices() {
        prices.clear(); var cfg = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new File(getDataFolder(), "prices.yml"));
        for (Material m : Material.values()) {
            if (!m.isItem() || m.isAir()) continue;
            double fallback = defaultPrice(m); double p = cfg.getDouble(m.name(), fallback);
            prices.put(m, Double.isFinite(p) && p >= 0 ? p : fallback);
            if (!cfg.contains(m.name())) cfg.set(m.name(), fallback);
        }
        try { cfg.save(new File(getDataFolder(), "prices.yml")); } catch (IOException e) { getLogger().severe("Cannot save prices.yml: " + e.getMessage()); }
    }
    private double defaultPrice(Material m) {
        String n = m.name();
        if (n.endsWith("_ORE") || n.equals("ANCIENT_DEBRIS") || n.contains("RAW_")) return 24;
        if (n.contains("DIAMOND")) return 32; if (n.contains("EMERALD")) return 28;
        if (n.contains("NETHERITE")) return 90; if (n.contains("GOLD")) return 12; if (n.contains("IRON")) return 8;
        if (n.contains("INGOT") || n.contains("NUGGET")) return 7;
        if (n.contains("WHEAT") || n.contains("CARROT") || n.contains("POTATO") || n.contains("BEETROOT") || n.contains("MELON") || n.contains("PUMPKIN")) return 2;
        if (n.contains("LOG") || n.contains("WOOD") || n.contains("PLANKS")) return 1.5;
        if (n.contains("SPAWN_EGG") || n.contains("ELYTRA") || n.contains("TRIDENT") || n.contains("MACE")) return 100;
        if (m.isEdible()) return 2.5;
        if (n.contains("SWORD") || n.contains("PICKAXE") || n.contains("AXE") || n.contains("SHOVEL") || n.contains("HOE") || n.contains("HELMET") || n.contains("CHESTPLATE") || n.contains("LEGGINGS") || n.contains("BOOTS")) return 15;
        return 1.0;
    }
    private void loadEnchantPrices() {
        enchantPrices.clear(); var cfg = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new File(getDataFolder(), "enchantments.yml"));
        for (Enchantment e : Registry.ENCHANTMENT) {
            if (e == null) continue; String key = e.getKey().getKey().toUpperCase(Locale.ROOT);
            Map<Integer, Double> levels = new HashMap<>();
            for (int level = 1; level <= Math.max(1, e.getMaxLevel()); level++) {
                double fallback = level * (e.isTreasure() ? 80.0 : 25.0);
                String path = key + "." + level; double value = cfg.getDouble(path, fallback);
                levels.put(level, Math.max(0, value)); if (!cfg.contains(path)) cfg.set(path, fallback);
            }
            enchantPrices.put(key, levels);
        }
        try { cfg.save(new File(getDataFolder(), "enchantments.yml")); } catch (IOException ex) { getLogger().warning("Could not save enchantments.yml: " + ex.getMessage()); }
    }
    private void hookEconomy() {
        try {
            Class<?> type = Class.forName("net.milkbowl.vault.economy.Economy");
            Object registration = Bukkit.getServicesManager().getRegistration(type);
            if (registration == null) { getLogger().warning("Vault economy provider not found; selling is disabled until one is installed."); return; }
            economy = registration.getClass().getMethod("getProvider").invoke(registration);
            depositMethod = type.getMethod("depositPlayer", Player.class, double.class);
            getLogger().info("Vault economy connected: " + economy.getClass().getName());
        } catch (ReflectiveOperationException | LinkageError ex) { getLogger().warning("Vault hook unavailable: " + ex.getMessage()); }
    }
    private String msg(String key) { var c = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new File(getDataFolder(), "messages.yml")); return c.getString(key, "<red>" + key); }
    private void tell(Player p, String key, Map<String,String> vars) { String s = msg(key); for (var e: vars.entrySet()) s=s.replace("{"+e.getKey()+"}",e.getValue()); p.sendMessage(mm.deserialize(getConfig().getString("prefix", "") + s)); }
    private Component text(String s) { return mm.deserialize(s); }
    private double enchantValue(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return 0; ItemMeta meta=item.getItemMeta(); double sum=0;
        for (var entry: meta.getEnchants().entrySet()) sum += enchantValue(entry.getKey(), entry.getValue());
        if (meta instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta book) { sum = 0; for (var entry: book.getStoredEnchants().entrySet()) sum += enchantValue(entry.getKey(), entry.getValue()); }
        return sum;
    }
    private double enchantValue(Enchantment e, int level) {
        String k=e.getKey().getKey().toUpperCase(Locale.ROOT); Map<Integer,Double> map=enchantPrices.get(k);
        if (map == null || map.isEmpty()) return Math.max(0, level*25.0);
        if (map.containsKey(level)) return map.get(level);
        int max=map.keySet().stream().mapToInt(Integer::intValue).max().orElse(1);
        return map.getOrDefault(max, 0.0) * level / max;
    }
    private double unitValue(ItemStack item) { if (item == null || item.getType().isAir() || blacklisted(item.getType())) return 0; return prices.getOrDefault(item.getType(), defaultPrice(item.getType())) + enchantValue(item); }
    private boolean blacklisted(Material m) { return getConfig().getStringList("blacklist").contains(m.name()); }
    private String money(double amount) { if (!Double.isFinite(amount)) return symbol+"0"; String[] units={"","K","M","B","T","Qa","Qi","Sx","Sp","Oc","No","Dc"}; int i=0; double v=amount; while(Math.abs(v)>=1000 && i<units.length-1){v/=1000;i++;} return symbol+new DecimalFormat(v>=100?"#,##0":v>=10?"#,##0.0":"#,##0.00").format(v)+units[i]; }
    private record Sale(double total, int count) {}
    private Sale scan(Player p) { double total=0; int count=0; for(ItemStack it:p.getInventory().getStorageContents()) if(it!=null && !it.getType().isAir()){double v=unitValue(it); if(v>0){total += v*it.getAmount(); count += it.getAmount();}} return new Sale(total,count); }
    private void openConfirm(Player p) { openConfirm(p, false); }
    private void openConfirm(Player p, boolean hand) {
        Sale sale; if (hand) { ItemStack held=p.getInventory().getItemInMainHand(); double unit=unitValue(held); sale=new Sale(unit*Math.max(0,held.getAmount()), unit>0?held.getAmount():0); } else sale=scan(p); if(sale.count==0){tell(p,"no-items",Map.of());return;}
        Inventory inv=Bukkit.createInventory(null,54,text(getConfig().getString("confirm-title","<dark_gray>Confirm Sale")));
        if (hand) pendingHand.add(p.getUniqueId()); else pendingHand.remove(p.getUniqueId());
        if (!hand) { int slot=0; for (ItemStack original:p.getInventory().getStorageContents()) { if (original==null || original.getType().isAir() || unitValue(original)<=0 || slot>=45) continue; ItemStack display=original.clone(); ItemMeta dm=display.getItemMeta(); double base=prices.getOrDefault(display.getType(),0.0), ench=enchantValue(display); List<Component> lore=new ArrayList<>(); lore.add(text("<gray>Price each: <gold>"+money(base+ench))); lore.add(text("<gray>Base Price: <gold>"+money(base))); lore.add(text("<gray>Enchantments: <gold>"+money(ench))); lore.add(text("<green>Total stack: "+money((base+ench)*display.getAmount()))); dm.lore(lore); display.setItemMeta(dm); inv.setItem(slot++,display); } }
        else { ItemStack original=p.getInventory().getItemInMainHand(); if(original!=null&&!original.getType().isAir()){ItemStack display=original.clone();ItemMeta dm=display.getItemMeta();double base=prices.getOrDefault(display.getType(),0.0),ench=enchantValue(display);dm.lore(List.of(text("<gray>Price each: <gold>"+money(base+ench)),text("<gray>Base Price: <gold>"+money(base)),text("<gray>Enchantments: <gold>"+money(ench)),text("<green>Total stack: "+money((base+ench)*display.getAmount()))));display.setItemMeta(dm);inv.setItem(22,display);} }
        inv.setItem(11,button(Material.LIME_STAINED_GLASS_PANE,"<green><bold>CONFIRM SALE</bold>",List.of("<gray>Items: <white>"+sale.count,"<gray>Total: <gold>"+money(sale.total)),"confirm"));
        inv.setItem(15,button(Material.RED_STAINED_GLASS_PANE,"<red><bold>CANCEL</bold>",List.of("<gray>Return without selling"),"cancel"));
        inv.setItem(13,button(Material.GOLD_INGOT,"<gold><bold>SALE SUMMARY</bold>",List.of("<gray>Sellable items: <white>"+sale.count,"<gray>Estimated payout: <gold>"+money(sale.total)),"info"));
        p.openInventory(inv);
    }
    private ItemStack button(Material m,String name,List<String> lore,String action){ItemStack it=new ItemStack(m);ItemMeta meta=it.getItemMeta();meta.displayName(text(name));meta.lore(lore.stream().map(this::text).toList());meta.getPersistentDataContainer().set(actionKey,PersistentDataType.STRING,action);it.setItemMeta(meta);return it;}
    private void executeSale(Player p, boolean hand) {
        if(economy==null || depositMethod==null){tell(p,"no-economy",Map.of());return;}
        PlayerInventory inv=p.getInventory(); double total=0; int count=0; ItemStack[] snapshot=null;
        if(hand){ItemStack it=inv.getItemInMainHand();double unit=unitValue(it);if(unit<=0){tell(p,"no-items",Map.of());return;} total=unit*it.getAmount();count=it.getAmount();}
        else {snapshot=inv.getStorageContents();for(ItemStack it:snapshot){if(it==null||it.getType().isAir())continue;double unit=unitValue(it);if(unit<=0)continue;total+=unit*it.getAmount();count+=it.getAmount();}}
        if(count==0||total<=0){tell(p,"no-items",Map.of());return;}
        try { Object response=depositMethod.invoke(economy,p,total); boolean success=(boolean)response.getClass().getMethod("transactionSuccess").invoke(response); if(!success)throw new IllegalStateException("Economy rejected transaction");
            if(hand) inv.setItemInMainHand(null); else { for(int i=0;i<snapshot.length;i++){ItemStack it=snapshot[i];if(it!=null&&!it.getType().isAir()&&unitValue(it)>0)snapshot[i]=null;} inv.setStorageContents(snapshot); }
            tell(p,"sold",Map.of("items",String.valueOf(count),"money",money(total))); logSale(p,count,total);
        } catch(Exception ex){getLogger().severe("Economy deposit failed for "+p.getName()+": "+ex.getMessage());p.sendMessage(text("<red>Payment failed. Contact an administrator; do not repeat the sale."));}
    }
    private synchronized void logSale(Player p,int count,double total){File f=new File(getDataFolder(),getConfig().getString("history-file","sales.csv"));boolean fresh=!f.exists();try(var w=new FileWriter(f,true)){if(fresh)w.write("timestamp,uuid,player,items,total\n");w.write(Instant.now()+","+p.getUniqueId()+","+p.getName()+","+count+","+total+"\n");}catch(IOException e){getLogger().warning("Could not write sales history: "+e.getMessage());}}
    private void openWorth(Player p,int page){List<Material> list=prices.keySet().stream().filter(m->!blacklisted(m)).sorted(Comparator.comparing(Enum::name)).toList();int per=45,max=Math.max(0,(list.size()-1)/per);page=Math.max(0,Math.min(page,max));Inventory inv=Bukkit.createInventory(null,54,text(getConfig().getString("worth-title","<dark_gray>ITEM WORTH")));int start=page*per;
        for(int i=start;i<Math.min(list.size(),start+per);i++){Material m=list.get(i);ItemStack it=new ItemStack(m);ItemMeta meta=it.getItemMeta();meta.displayName(text("<aqua>"+pretty(m.name())));meta.lore(List.of(text("<gray>Base price: <gold>"+money(prices.get(m))),text("<dark_gray>Enchantments add extra value")));it.setItemMeta(meta);inv.setItem(i-start,it);}
        inv.setItem(45,button(Material.ARROW,"<yellow>Previous",List.of(),"worth:"+(page-1)));inv.setItem(49,button(Material.BOOK,"<aqua>Page "+(page+1)+" / "+(max+1),List.of("<gray>Use /sell price <item> for details"),"info"));inv.setItem(53,button(Material.ARROW,"<yellow>Next",List.of(),"worth:"+(page+1)));p.openInventory(inv);
    }
    private String pretty(String s){String[] a=s.toLowerCase(Locale.ROOT).split("_");StringJoiner j=new StringJoiner(" ");for(String x:a)j.add(Character.toUpperCase(x.charAt(0))+x.substring(1));return j.toString();}
    private void showWorth(Player p,ItemStack it){if(it==null||it.getType().isAir()){tell(p,"no-items",Map.of());return;}double base=prices.getOrDefault(it.getType(),0.0), ench=enchantValue(it);p.sendMessage(text("<gold><bold>TITAN SELL VALUE</bold>"));p.sendMessage(text("<gray>Item: <white>"+pretty(it.getType().name())));p.sendMessage(text("<gray>Base: <gold>"+money(base)));p.sendMessage(text("<gray>Enchantments: <gold>"+money(ench)));p.sendMessage(text("<gray>Total per item: <green>"+money(base+ench)));}

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(command.getName().equalsIgnoreCase("worth")){if(!(sender instanceof Player p)){sender.sendMessage("Player only");return true;}openWorth(p,0);return true;}
        if(args.length>0 && args[0].equalsIgnoreCase("reload")){if(!sender.hasPermission("titansell.admin")){sender.sendMessage(text(msg("no-permission")));return true;}reloadConfig();loadPrices();loadEnchantPrices();symbol=getConfig().getString("currency-symbol","$");hookEconomy();sender.sendMessage(text(msg("reload")));return true;}
        if(!(sender instanceof Player p)){sender.sendMessage("This command can only be used by a player.");return true;}if(!p.hasPermission("titansell.use")){tell(p,"no-permission",Map.of());return true;}
        if(args.length==0){openConfirm(p);return true;}
        switch(args[0].toLowerCase(Locale.ROOT)){
            case "all","inventory" -> {if(getConfig().getBoolean("confirm-sales",true))openConfirm(p);else executeSale(p,false);}
            case "hand" -> {if(getConfig().getBoolean("confirm-sales",true))openConfirm(p,true);else executeSale(p,true);}
            case "worth" -> openWorth(p,0);
            case "price" -> {if(args.length<2){p.sendMessage(text("<yellow>Usage: /sell price <material>"));return true;}Material m=Material.matchMaterial(args[1]);if(m==null){p.sendMessage(text("<red>Unknown material."));return true;}p.sendMessage(text("<gray>"+pretty(m.name())+" base price: <gold>"+money(prices.getOrDefault(m,0.0))));}
            case "setprice" -> {if(!p.hasPermission("titansell.admin")){tell(p,"no-permission",Map.of());return true;}if(args.length<3){p.sendMessage(text("<yellow>Usage: /sell setprice <material> <price>"));return true;}Material m=Material.matchMaterial(args[1]);try{double v=Double.parseDouble(args[2]);if(m==null||!m.isItem()||m.isAir()||!Double.isFinite(v)||v<0)throw new NumberFormatException();prices.put(m,v);var c=org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new File(getDataFolder(),"prices.yml"));c.set(m.name(),v);c.save(new File(getDataFolder(),"prices.yml"));p.sendMessage(text("<green>Updated "+m.name()+" to "+money(v)));}catch(Exception e){tell(p,"invalid-price",Map.of());}}
            case "enchantprice" -> {if(!p.hasPermission("titansell.admin")){tell(p,"no-permission",Map.of());return true;}if(args.length<4){p.sendMessage(text("<yellow>Usage: /sell enchantprice <enchantment> <level> <price>"));return true;}try{String key=args[1].toUpperCase(Locale.ROOT);int level=Integer.parseInt(args[2]);double value=Double.parseDouble(args[3]);if(level<1||value<0||!Double.isFinite(value)||!enchantPrices.containsKey(key))throw new IllegalArgumentException();enchantPrices.get(key).put(level,value);var c=org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new File(getDataFolder(),"enchantments.yml"));c.set(key+"."+level,value);c.save(new File(getDataFolder(),"enchantments.yml"));p.sendMessage(text("<green>Updated enchantment value."));}catch(Exception e){tell(p,"invalid-price",Map.of());}}
            default -> p.sendMessage(text("<yellow>Usage: /sell [all|hand|inventory|worth|price|setprice|enchantprice|reload]"));
        }return true;
    }
    @Override public List<String> onTabComplete(CommandSender s,Command c,String a,String[] args){if(args.length==1)return Arrays.asList("all","hand","inventory","worth","price","setprice","enchantprice","reload").stream().filter(x->x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();if(args.length==2&&(args[0].equalsIgnoreCase("price")||args[0].equalsIgnoreCase("setprice")))return Arrays.stream(Material.values()).filter(Material::isItem).map(m->m.name().toLowerCase(Locale.ROOT)).filter(x->x.startsWith(args[1].toLowerCase(Locale.ROOT))).limit(80).toList();if(args.length==2&&args[0].equalsIgnoreCase("enchantprice"))return enchantPrices.keySet().stream().filter(x->x.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).toList();return List.of();}
    @EventHandler public void click(InventoryClickEvent e){if(!(e.getWhoClicked() instanceof Player p))return;String title=e.getView().title().toString();if(!title.contains("TITAN")&&!title.contains("Confirm Sale")&&!title.contains("ITEM WORTH"))return;e.setCancelled(true);if(e.getClickedInventory()==null||e.getClickedInventory()!=e.getView().getTopInventory())return;ItemStack it=e.getCurrentItem();if(it==null||!it.hasItemMeta())return;String action=it.getItemMeta().getPersistentDataContainer().get(actionKey,PersistentDataType.STRING);if(action==null)return;if(action.equals("confirm")){boolean hand=pendingHand.remove(p.getUniqueId());p.closeInventory();executeSale(p,hand);}else if(action.equals("cancel")){p.closeInventory();tell(p,"cancelled",Map.of());}else if(action.startsWith("worth:")){try{openWorth(p,Integer.parseInt(action.substring(6)));}catch(NumberFormatException ignored){}}}
    @EventHandler public void drag(InventoryDragEvent e){String title=e.getView().title().toString();if(title.contains("TITAN")||title.contains("Confirm Sale")||title.contains("ITEM WORTH"))e.setCancelled(true);}
    @EventHandler public void close(InventoryCloseEvent e){pendingConfirm.remove(e.getPlayer().getUniqueId());}
}
