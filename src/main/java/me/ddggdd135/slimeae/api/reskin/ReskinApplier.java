package me.ddggdd135.slimeae.api.reskin;

import java.io.IOException;
import java.util.ArrayList;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;

/**
 * 换肤物品构造工具：直接替换物品 Material 并完整保留原有 PDC（含 slimefun:slimefun_item）
 * 与名称、Lore、ItemFlag。放置时 Slimefun 按原 ID 识别，世界方块天然呈现新外观。
 */
public class ReskinApplier {

    private ReskinApplier() {}

    /**
     * 构造换肤后的物品：Material 改为皮肤材质，头颅保留 OwnerProfile，原物品全部 PDC 数据保持不变。
     *
     * @param target 原 SlimeAE 方块物品
     * @param skinMaterial 皮肤材质（必须为可放置方块）
     * @param profile 头颅纹理，仅当 skinMaterial 为 PLAYER_HEAD 时生效，可为 null
     * @return 换肤后的新物品，材质非法或元数据不可用时返回 null
     */
    @Nullable
    public static ItemStack applySkinToItem(
            @Nonnull ItemStack target, @Nonnull Material skinMaterial, @Nullable PlayerProfile profile) {
        if (!skinMaterial.isBlock() || skinMaterial.isAir()) return null;

        ItemStack result = new ItemStack(skinMaterial, target.getAmount());
        ItemMeta sourceMeta = target.getItemMeta();
        ItemMeta resultMeta = result.getItemMeta();
        if (sourceMeta == null || resultMeta == null) return null;

        // 完整复制 PDC：保留 slimefun:slimefun_item、存储元件 UUID 等全部数据（兼容 1.20.1 基线）
        try {
            resultMeta
                    .getPersistentDataContainer()
                    .readFromBytes(sourceMeta.getPersistentDataContainer().serializeToBytes(), true);
        } catch (IOException e) {
            return null;
        }
        if (sourceMeta.hasDisplayName()) {
            resultMeta.setDisplayName(sourceMeta.getDisplayName());
        }
        if (sourceMeta.hasLore() && sourceMeta.getLore() != null) {
            resultMeta.setLore(new ArrayList<>(sourceMeta.getLore()));
        }
        if (!sourceMeta.getItemFlags().isEmpty()) {
            resultMeta.addItemFlags(sourceMeta.getItemFlags().toArray(ItemFlag[]::new));
        }
        ReskinDataManager.stripLegacyReskinData(resultMeta);

        if (profile != null && resultMeta instanceof SkullMeta skullMeta) {
            skullMeta.setOwnerProfile(profile);
        }

        result.setItemMeta(resultMeta);
        return result;
    }

    /** 从皮肤物品提取头颅纹理；非头颅或无纹理时返回 null。 */
    @Nullable
    public static PlayerProfile extractSkinProfile(@Nonnull ItemStack skin) {
        if (skin.getType() != Material.PLAYER_HEAD) return null;
        if (!(skin.getItemMeta() instanceof SkullMeta skullMeta)) return null;
        PlayerProfile profile = skullMeta.getOwnerProfile();
        return profile == null ? null : profile.clone();
    }
}
