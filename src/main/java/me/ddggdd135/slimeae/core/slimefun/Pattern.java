package me.ddggdd135.slimeae.core.slimefun;

import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.utils.SlimefunUtils;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.guguslimefunlib.libraries.colors.CMIChatColor;
import me.ddggdd135.guguslimefunlib.libraries.nbtapi.NBT;
import me.ddggdd135.guguslimefunlib.libraries.nbtapi.NBTType;
import me.ddggdd135.guguslimefunlib.libraries.nbtapi.iface.ReadWriteNBT;
import me.ddggdd135.guguslimefunlib.libraries.nbtapi.iface.ReadableNBT;
import me.ddggdd135.slimeae.api.autocraft.CraftTaskSerializer;
import me.ddggdd135.slimeae.api.autocraft.CraftType;
import me.ddggdd135.slimeae.api.autocraft.CraftingRecipe;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.utils.ItemUtils;
import me.ddggdd135.slimeae.utils.RecipeUtils;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public class Pattern extends SlimefunItem {
    private static final Map<UUID, CraftingRecipe> cache = new HashMap<>();
    /** 服务器完全加载后为 true：此后才允许把解析失败的样板标记为废弃，并尝试复活历史废弃样板。 */
    private static volatile boolean recipeResolutionReady = false;
    /** 本次会话已尝试复活过的样板 uuid（每次重启清空，避免同一会话内反复重试）。 */
    private static final Set<UUID> retriedThisSession = Collections.newSetFromMap(new ConcurrentHashMap<>());
    public static final String UUID_KEY = "uuid";
    public static final String RECIPE_KEY = "recipe";
    public static final String DEPRECATED_KEY = "deprecated";
    public static final String INPUT_KEY = "input";
    public static final String OUTPUT_KEY = "output";
    public static final String CRAFTING_TYPE_KEY = "crafting_type";
    /** 紧凑格式版本号：写入 FORMAT_KEY。旧样板无此字段，按旧格式（完整 ItemStack NBT）读取。 */
    public static final String FORMAT_KEY = "format";
    public static final String COMPACT_RECIPE_KEY = "compact_recipe";
    private static final int FORMAT_COMPACT_RECIPE = 2;
    private static final String DEPRECATED_LORE = "&c已废弃：配方不存在";

    public Pattern(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Nullable public static CraftingRecipe getRecipe(@Nonnull ItemStack itemStack) {
        UUID uuid = NBT.get(itemStack, x -> {
            return x.getUUID(UUID_KEY);
        });

        if (uuid != null && cache.containsKey(uuid)) {
            return cache.get(uuid);
        }

        boolean deprecated = NBT.get(itemStack, x -> {
            return x.hasTag(DEPRECATED_KEY, NBTType.NBTTagByte);
        });
        if (deprecated) {
            // 废弃样板保留配方数据：服务器完全加载后（附属物品/配方表就绪）每次重启尝试复活一次。
            // 不写缓存：保证 ready 后的每次读取都能走到重试分支，而不是被缓存中的 null 短路。
            boolean canRetry = recipeResolutionReady
                    && uuid != null
                    && retriedThisSession.add(uuid)
                    && hasRecipeData(itemStack);
            if (!canRetry) {
                return null;
            }
            clearDeprecatedMark(itemStack);
        }

        CraftingRecipe craftingRecipe = cache.get(uuid);
        if (craftingRecipe == null) {
            craftingRecipe = NBT.get(itemStack, x -> {
                if (!x.hasTag(RECIPE_KEY, NBTType.NBTTagCompound)) return null;
                ReadableNBT compound = x.getCompound(RECIPE_KEY);

                // 紧凑格式（format=2）：复用任务持久化的引用式序列化，纯原版/粘液科物品只存 ID+数量，
                // 仅复杂 NBT 物品落完整序列化，避免样板本体携带多份完整 ItemStack NBT。
                Integer format = compound.getInteger(FORMAT_KEY);
                if (format != null && format == FORMAT_COMPACT_RECIPE) {
                    String compact = compound.getString(COMPACT_RECIPE_KEY);
                    if (compact == null || compact.isEmpty()) return null;
                    try {
                        return CraftTaskSerializer.deserializeRecipe(compact.getBytes(StandardCharsets.UTF_8));
                    } catch (RuntimeException ignored) {
                        return null;
                    }
                }

                // 旧格式回退：完整 ItemStack NBT 数组（旧样板无损可读）
                String typeName = compound.getString(CRAFTING_TYPE_KEY);
                CraftType craftType = CraftType.fromName(typeName);
                if (craftType == null) {
                    craftType = CraftType.COOKING;
                }
                ItemStack[] parsedInput = Arrays.stream(compound.getItemStackArray(INPUT_KEY))
                        .filter(y -> !SlimefunUtils.isItemSimilar(y, MenuItems.EMPTY, false, false))
                        .toArray(ItemStack[]::new);
                ItemStack[] parsedOutput = Arrays.stream(compound.getItemStackArray(OUTPUT_KEY))
                        .filter(y -> !SlimefunUtils.isItemSimilar(y, MenuItems.EMPTY, false, false))
                        .toArray(ItemStack[]::new);
                return new CraftingRecipe(craftType, parsedInput, parsedOutput);
            });

            if (craftingRecipe == null) {
                // 服务器完全加载前不标记废弃：等附属物品/配方表就绪后再判，避免启动早期误判不可逆
                if (recipeResolutionReady) {
                    markDeprecated(itemStack, uuid);
                }
                return null;
            }

            if (craftingRecipe != null) {
                if (craftingRecipe.getCraftType().isSmall()
                        && !craftingRecipe.getCraftType().isVanilla()
                        && craftingRecipe.getCraftType() != CraftType.COOKING) {
                    CraftingRecipe newRecipe =
                            RecipeUtils.getRecipe(craftingRecipe.getInput(), craftingRecipe.getOutput());
                    if (newRecipe == null) {
                        // 服务器完全加载前不标记废弃：配方表可能尚未注册完成
                        if (recipeResolutionReady) {
                            markDeprecated(itemStack, uuid);
                        }
                        return null;
                    } else if (!newRecipe.equals(craftingRecipe)) {
                        craftingRecipe = newRecipe;
                        setRecipe(itemStack, craftingRecipe);
                        uuid = NBT.get(itemStack, x -> {
                            return x.getUUID(UUID_KEY);
                        });
                    }
                }
            }

            if (uuid != null) {
                cache.put(uuid, craftingRecipe);
            }
        }

        return craftingRecipe;
    }

    private static void markDeprecated(@Nonnull ItemStack itemStack, @Nullable UUID oldUuid) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            List<String> lore = meta.getLore() == null ? new ArrayList<>() : new ArrayList<>(meta.getLore());
            boolean hasDeprecatedLore =
                    lore.stream().anyMatch(line -> CMIChatColor.stripColor(line).contains("已废弃"));
            if (!hasDeprecatedLore) {
                lore.add(DEPRECATED_LORE);
                meta.setLore(CMIChatColor.translate(lore));
                itemStack.setItemMeta(meta);
            }
        }

        NBT.modify(itemStack, x -> {
            x.setBoolean(DEPRECATED_KEY, true);
            // 保留 RECIPE_KEY 配方数据：废弃可能只是"暂时解析失败"（附属物品/配方表未就绪），
            // 删数据会导致不可逆损坏。下次重启（cache 清空）后由 getRecipe 的重试分支尝试复活。
        });

        UUID currentUuid = NBT.get(itemStack, x -> {
            return x.getUUID(UUID_KEY);
        });
        if (currentUuid != null) {
            cache.put(currentUuid, null);
        } else if (oldUuid != null) {
            cache.put(oldUuid, null);
        }
    }

    /** 服务器完全加载后调用：此后允许标记废弃，并触发全网重新收集配方，补上延后期漏掉的样板。 */
    public static void markResolutionReady() {
        recipeResolutionReady = true;
        // 附属配方此时已注册完整，清掉可能过早固化的输入/候选索引
        RecipeUtils.invalidateRecipeIndex();
        try {
            SlimeAEPlugin plugin = SlimeAEPlugin.getInstance();
            if (plugin != null) {
                for (NetworkInfo info : plugin.getNetworkData().AllNetworkData) {
                    info.setNeedsRecipeUpdate(true);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 新会话开始（启动/重载）时重置：禁止标记废弃，清空本会话重试记录。 */
    public static void resetResolutionReady() {
        recipeResolutionReady = false;
        retriedThisSession.clear();
    }

    /** 样板是否带有废弃标记。 */
    public static boolean isDeprecated(@Nonnull ItemStack itemStack) {
        return NBT.get(itemStack, x -> {
            return x.hasTag(DEPRECATED_KEY, NBTType.NBTTagByte);
        });
    }

    private static boolean hasRecipeData(@Nonnull ItemStack itemStack) {
        return NBT.get(itemStack, x -> {
            return x.hasTag(RECIPE_KEY, NBTType.NBTTagCompound);
        });
    }

    /** 清除废弃标记与 lore 中的"已废弃"行（先改 meta 再改 NBT，避免修改顺序导致名称丢失）。 */
    private static void clearDeprecatedMark(@Nonnull ItemStack itemStack) {
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null && meta.hasLore()) {
            List<String> lore = new ArrayList<>(meta.getLore());
            lore.removeIf(line -> CMIChatColor.stripColor(line).contains("已废弃"));
            meta.setLore(lore.isEmpty() ? null : CMIChatColor.translate(lore));
            itemStack.setItemMeta(meta);
        }
        NBT.modify(itemStack, x -> {
            x.removeKey(DEPRECATED_KEY);
        });
    }

    @Nonnull
    public static void setRecipe(@Nonnull ItemStack itemStack, @Nonnull CraftingRecipe recipe) {
        ItemMeta meta = itemStack.getItemMeta();
        ItemStack[] inputs = recipe.getInput();
        List<String> lore = new ArrayList<>();
        if (recipe.getCraftType().isLarge()) {
            lore.add("&e大型配方");
            lore.add("");
            inputs = ItemUtils.createItems(ItemUtils.getAmounts(inputs));
        }
        lore.add("&a输入");
        for (ItemStack input : inputs) {
            if (input == null || input.getType().isAir()) continue;
            lore.add("  &e- &f" + ItemUtils.getItemName(input) + "&f x " + input.getAmount());
        }
        lore.add("&e输出");
        for (ItemStack output : recipe.getOutput()) {
            if (output == null || output.getType().isAir()) continue;
            lore.add("  &e- &f" + ItemUtils.getItemName(output) + "&f x " + output.getAmount());
        }

        meta.setLore(CMIChatColor.translate(lore));
        itemStack.setItemMeta(meta);
        // 先clone meta 不然nbt修改后因为bug会导致名称丢失

        UUID uuid = UUID.randomUUID();

        ItemStack[] compactInput = compactItemStacks(recipe.getInput());
        ItemStack[] compactOutput = compactItemStacks(recipe.getOutput());

        // 紧凑格式：复用 CraftTaskSerializer 的引用式序列化（纯原版/粘液科物品只存 ID+数量，
        // 仅复杂 NBT 物品完整序列化），取代逐槽完整 ItemStack NBT，降低样板体积与数据库写入量。
        // 沿用 compact 后的数组，与旧格式的输入语义保持一致。
        CraftingRecipe compactRecipe = new CraftingRecipe(recipe.getCraftType(), compactInput, compactOutput);
        String compactData = new String(CraftTaskSerializer.serializeRecipe(compactRecipe), StandardCharsets.UTF_8);

        NBT.modify(itemStack, x -> {
            if (x.hasTag(DEPRECATED_KEY)) x.removeKey(DEPRECATED_KEY);
            if (x.hasTag(RECIPE_KEY)) x.removeKey(RECIPE_KEY);
            ReadWriteNBT compound = x.getOrCreateCompound(RECIPE_KEY);
            compound.setInteger(FORMAT_KEY, FORMAT_COMPACT_RECIPE);
            compound.setString(COMPACT_RECIPE_KEY, compactData);
            // 旧字段 INPUT_KEY/OUTPUT_KEY/CRAFTING_TYPE_KEY 不再写入：新样板不再携带完整 ItemStack NBT。
            // 读侧按 FORMAT_KEY 分流，旧样板（无 FORMAT_KEY）仍走原 ItemStack 数组路径。
            x.setUUID(UUID_KEY, uuid);
        });
        cache.put(uuid, recipe);
    }

    @Nonnull
    private static ItemStack[] compactItemStacks(@Nonnull ItemStack[] items) {
        ItemStack[] result = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            result[i] = compactItemStack(items[i]);
        }
        return result;
    }

    @Nullable private static ItemStack compactItemStack(@Nullable ItemStack item) {
        if (item == null || item.getType().isAir()) return item;
        String sfId = me.ddggdd135.slimeae.utils.ItemUtils.getSlimefunId(item);
        if (sfId != null) {
            SlimefunItem sfItem = SlimefunItem.getById(sfId);
            if (sfItem != null) {
                ItemStack canonical = sfItem.getItem().clone();
                canonical.setAmount(item.getAmount());
                return canonical;
            }
        }
        return item;
    }
}
