package me.ddggdd135.slimeae.api.autocraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.items.ItemStorage;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

public final class CraftTaskSerializer {

    private CraftTaskSerializer() {}

    public static byte[] serializeRecipe(CraftingRecipe recipe) {
        return serializeRecipe(recipe, null);
    }

    /** 只有自动补货订单保存目标。旧记录无此字段，仍可按原有步骤恢复。 */
    public static byte[] serializeRecipe(CraftingRecipe recipe, @Nullable ItemKey target) {
        return serializeRecipe(recipe, target, null);
    }

    public static byte[] serializeRecipe(
            CraftingRecipe recipe, @Nullable ItemKey target, @Nullable CraftInterruption cancellation) {
        JsonObject obj = recipeData(recipe);
        if (target != null) obj.addProperty("target", serializeItem(target.getItemStack()));
        if (cancellation != null) obj.addProperty("cancelReason", cancellation.name());
        return obj.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 仍以 is_cancelling 判定任务是否取消。旧记录或未知原因均显示通用提示。 */
    @Nullable public static CraftInterruption deserializeCancellation(@Nullable JsonObject obj, boolean cancelling) {
        if (!cancelling) return null;
        JsonElement stored = obj == null ? null : obj.get("cancelReason");
        if (stored != null && stored.isJsonPrimitive()) {
            for (CraftInterruption reason : CraftInterruption.values()) {
                if (reason.name().equals(stored.getAsString())) return reason;
            }
        }
        return CraftInterruption.CANCELLED;
    }

    private static JsonObject recipeData(CraftingRecipe recipe) {
        JsonObject obj = new JsonObject();
        obj.addProperty("craftType", recipe.getCraftType().name());
        obj.add("input", serializeItemArray(recipe.getInput()));
        obj.add("output", serializeItemArray(recipe.getOutput()));
        return obj;
    }

    @Nullable public static ItemKey deserializeTarget(JsonObject obj) {
        if (!obj.has("target")) return null;
        Object target = SerializeUtils.string2Object(obj.get("target").getAsString());
        if (!(target instanceof ItemStack item) || item.getType().isAir()) {
            throw new IllegalArgumentException("无法读取自动补货目标");
        }
        return new ItemKey(item);
    }

    public static CraftingRecipe deserializeRecipe(byte[] data) {
        return deserializeRecipe(JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject());
    }

    public static CraftingRecipe deserializeRecipe(JsonObject obj) {
        String typeName = obj.get("craftType").getAsString();
        CraftType craftType = CraftType.fromName(typeName);
        if (craftType == null) return null;
        ItemStack[] input = deserializeItemArray(obj.getAsJsonArray("input"));
        ItemStack[] output = deserializeItemArray(obj.getAsJsonArray("output"));
        if (input == null || output == null) return null;
        return new CraftingRecipe(craftType, input, output);
    }

    public static byte[] serializeSteps(List<CraftStep> steps) {
        JsonArray arr = new JsonArray();
        for (int i = 0; i < steps.size(); i++) {
            CraftStep step = steps.get(i);
            JsonObject obj = new JsonObject();
            obj.addProperty("index", i);
            obj.add("recipe", recipeData(step.getRecipe()));
            obj.addProperty("amount", step.getAmount());
            JsonArray devices = new JsonArray();
            for (Location loc : step.getRunningDevices()) {
                devices.add(serializeLocation(loc));
            }
            obj.add("runningDevices", devices);
            obj.addProperty("virtualRunning", step.getVirtualRunning());
            obj.addProperty("virtualProcess", step.getVirtualProcess());
            arr.add(obj);
        }
        return arr.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static List<CraftStep> deserializeSteps(byte[] data) {
        return deserializeSteps(JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonArray());
    }

    public static List<CraftStep> deserializeSteps(JsonArray arr) {
        List<CraftStep> steps = new ArrayList<>();
        for (JsonElement elem : arr) {
            JsonObject obj = elem.getAsJsonObject();
            CraftingRecipe recipe = deserializeRecipe(obj.getAsJsonObject("recipe"));
            if (recipe == null) return null;
            long amount = obj.get("amount").getAsBigDecimal().longValueExact();
            if (amount < 0) throw new IllegalArgumentException("合成步骤剩余次数不能为负");
            CraftStep step = new CraftStep(recipe, amount);
            if (obj.has("runningDevices")) {
                for (JsonElement devElem : obj.getAsJsonArray("runningDevices")) {
                    Location loc = deserializeLocation(devElem.getAsJsonObject());
                    step.addRunningDevice(loc);
                }
            }
            int running = obj.has("virtualRunning") ? obj.get("virtualRunning").getAsBigDecimal().intValueExact() : 0;
            int progress = obj.has("virtualProcess") ? obj.get("virtualProcess").getAsBigDecimal().intValueExact() : 0;
            if (running < 0 || progress < 0) throw new IllegalArgumentException("在制批次或进度不能为负");
            step.setVirtualRunning(running);
            step.setVirtualProcess(progress);
            steps.add(step);
        }
        return steps;
    }

    /** 对应 CraftStep.isCompleted()。挂起时可能刚收走最后一批产物，步骤还未移除，旧配方也可能已失效。 */
    public static boolean hasUnfinishedSteps(JsonArray steps) {
        JsonPrimitive zero = new JsonPrimitive(0);
        for (JsonElement element : steps) {
            JsonObject step = element.getAsJsonObject();
            if (!zero.equals(step.get("amount"))
                    || (step.has("virtualRunning") && !zero.equals(step.get("virtualRunning")))
                    || (step.has("runningDevices") && (!step.get("runningDevices").isJsonArray()
                            || !step.getAsJsonArray("runningDevices").isEmpty()))) {
                return true;
            }
        }
        return false;
    }

    /** 旧备份可能含有尚未结算的虚拟批次。退款只读输入，不依赖设备、世界或配方类型仍存在。 */
    public static void refundVirtualInputs(JsonArray steps, ItemStorage storage) {
        for (JsonElement element : steps) {
            JsonObject step = element.getAsJsonObject();
            if (!step.has("virtualRunning")) continue;
            int batches = step.get("virtualRunning").getAsBigDecimal().intValueExact();
            if (batches == 0) continue;
            ItemStack[] inputs = deserializeItemArray(step.getAsJsonObject("recipe").getAsJsonArray("input"));
            if (inputs == null) throw new IllegalArgumentException("无法读取虚拟合成在途原料");
            CraftStep.credit(storage, ItemUtils.getAmounts(inputs), batches);
        }
    }

    public static byte[] serializeDeps(Map<CraftStep, Set<CraftStep>> deps, List<CraftStep> steps) {
        Map<CraftStep, Integer> stepIndex = new IdentityHashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            stepIndex.put(steps.get(i), i);
        }
        JsonObject obj = new JsonObject();
        for (Map.Entry<CraftStep, Set<CraftStep>> entry : deps.entrySet()) {
            Integer idx = stepIndex.get(entry.getKey());
            if (idx == null) continue;
            JsonArray depArr = new JsonArray();
            for (CraftStep dep : entry.getValue()) {
                Integer depIdx = stepIndex.get(dep);
                if (depIdx != null) depArr.add(depIdx);
            }
            obj.add(String.valueOf(idx), depArr);
        }
        return obj.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static Map<CraftStep, Set<CraftStep>> deserializeDeps(byte[] data, List<CraftStep> steps) {
        return deserializeDeps(JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject(), steps);
    }

    public static Map<CraftStep, Set<CraftStep>> deserializeDeps(JsonObject obj, List<CraftStep> steps) {
        Map<CraftStep, Set<CraftStep>> deps = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            int idx = Integer.parseInt(entry.getKey());
            if (idx < 0 || idx >= steps.size()) throw new IllegalArgumentException("合成步骤索引越界");
            CraftStep step = steps.get(idx);
            Set<CraftStep> depSet = new HashSet<>();
            for (JsonElement e : entry.getValue().getAsJsonArray()) {
                int depIdx = e.getAsBigDecimal().intValueExact();
                if (depIdx < 0 || depIdx >= steps.size() || depIdx == idx) {
                    throw new IllegalArgumentException("合成依赖索引无效");
                }
                depSet.add(steps.get(depIdx));
            }
            // 空依赖表示可以立即并行。缺少整个图才表示旧版串行任务。
            deps.put(step, depSet);
        }
        return deps;
    }

    public static byte[] serializeStorage(ItemStorage storage) {
        JsonArray arr = new JsonArray();
        for (Map.Entry<ItemKey, Long> entry : storage.getStorageUnsafe().keyEntrySet()) {
            if (entry.getValue() <= 0) continue;
            JsonObject obj = new JsonObject();
            obj.addProperty("item", serializeItem(entry.getKey().getItemStack()));
            obj.addProperty("amount", entry.getValue());
            arr.add(obj);
        }
        return arr.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static ItemStorage deserializeStorage(byte[] data) {
        return deserializeStorage(JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonArray());
    }

    public static ItemStorage deserializeStorage(JsonArray arr) {
        ItemStorage storage = new ItemStorage();
        for (JsonElement elem : arr) {
            JsonObject obj = elem.getAsJsonObject();
            String itemStr = obj.get("item").getAsString();
            long amount = obj.get("amount").getAsBigDecimal().longValueExact();
            Object deserialized = SerializeUtils.string2Object(itemStr);
            // 任一条目不可读时保留整条记录，禁止以部分库存完成退款后删除原始存档。
            if (!(deserialized instanceof ItemStack itemStack) || amount <= 0 || itemStack.getType().isAir()) return null;
            ItemKey key = new ItemKey(itemStack);
            var items = storage.getStorageUnsafe();
            items.putKey(key, Math.addExact(items.getOrDefault(key, 0L), amount));
        }
        return storage;
    }

    public static String serializeCompletedSteps(Set<CraftStep> completed, List<CraftStep> allSteps) {
        Map<CraftStep, Integer> stepIndex = new IdentityHashMap<>();
        for (int i = 0; i < allSteps.size(); i++) {
            stepIndex.put(allSteps.get(i), i);
        }
        StringBuilder sb = new StringBuilder();
        for (CraftStep step : completed) {
            Integer idx = stepIndex.get(step);
            if (idx != null) {
                if (sb.length() > 0) sb.append(",");
                sb.append(idx);
            }
        }
        return sb.toString();
    }

    public static Set<Integer> deserializeCompletedIndices(String data) {
        Set<Integer> indices = new HashSet<>();
        if (data == null || data.isEmpty()) return indices;
        for (String s : data.split(",")) {
            indices.add(Integer.parseInt(s.trim()));
        }
        return indices;
    }

    private static String serializeItem(ItemStack item) {
        String encoded = SerializeUtils.object2String(item);
        if (encoded.isBlank()) throw new IllegalStateException("物品序列化失败，不能移交合成任务");
        return encoded;
    }

    private static JsonArray serializeItemArray(ItemStack[] items) {
        JsonArray arr = new JsonArray();
        int length = items.length;
        while (length > 0 && (items[length - 1] == null || items[length - 1].getType().isAir())) length--;
        for (int i = 0; i < length; i++) {
            ItemStack item = items[i];
            JsonObject obj = new JsonObject();
            // 用旧格式也认识的 AIR 保留配方内部空槽，否则重启后无法匹配原样板。
            boolean empty = item == null || item.getType().isAir();
            obj.addProperty("item", empty ? "VANILLA_AIR" : serializeItem(item));
            obj.addProperty("amount", empty ? 1 : item.getAmount());
            arr.add(obj);
        }
        return arr;
    }

    private static ItemStack[] deserializeItemArray(JsonArray arr) {
        List<ItemStack> list = new ArrayList<>();
        for (JsonElement elem : arr) {
            JsonObject obj = elem.getAsJsonObject();
            String itemStr = obj.get("item").getAsString();
            int amount = obj.get("amount").getAsBigDecimal().intValueExact();
            if (amount <= 0) return null;
            Object deserialized = SerializeUtils.string2Object(itemStr);
            if (deserialized instanceof ItemStack itemStack) {
                itemStack.setAmount(amount);
                list.add(itemStack);
            } else {
                return null;
            }
        }
        return list.toArray(new ItemStack[0]);
    }

    private static JsonObject serializeLocation(Location loc) {
        JsonObject obj = new JsonObject();
        obj.addProperty("world", loc.getWorld().getName());
        obj.addProperty("x", loc.getBlockX());
        obj.addProperty("y", loc.getBlockY());
        obj.addProperty("z", loc.getBlockZ());
        return obj;
    }

    /** 所属世界可能稍后才加载。保留挂起记录以便重试，不能当作设备已结算或配方损坏。 */
    public static final class DeviceWorldUnavailable extends IllegalStateException {
        private DeviceWorldUnavailable(String world) {
            super("在制设备所属世界尚未加载 " + world);
        }
    }

    private static Location deserializeLocation(JsonObject obj) {
        String worldName = obj.get("world").getAsString();
        World world = Bukkit.getWorld(worldName);
        if (world == null) throw new DeviceWorldUnavailable(worldName);
        int x = obj.get("x").getAsBigDecimal().intValueExact();
        int y = obj.get("y").getAsBigDecimal().intValueExact();
        int z = obj.get("z").getAsBigDecimal().intValueExact();
        return new Location(world, x, y, z);
    }
}
