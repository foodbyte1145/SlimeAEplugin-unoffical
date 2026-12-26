package me.ddggdd135.slimeae.api.interfaces;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.lang.ref.WeakReference;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.logging.Level;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.block.Block;

/** 按一次卡槽读取同时生成数量、加速增量与功能卡调用顺序，不强引用卸载的菜单。 */
final class CardSnapshot<C> extends AbstractMap<C, Integer> {
    /** 第三方总线可能定制任一环节，只有两个默认实现都在使用时才能合并查表。 */
    static final ClassValue<Boolean> DEFAULT_BUS_HOOKS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                for (String method : List.of("tickFunctionalCards", "computeAccelerationMultiplier")) {
                    if (type.getMethod(method, Block.class, SlimefunItem.class, SlimefunBlockData.class)
                            .getDeclaringClass() != ICardHolder.class) return false;
                }
                return true;
            } catch (NoSuchMethodException | LinkageError ex) {
                SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING,
                        "Cannot inspect card callbacks on " + type.getName(), ex);
                return false;
            }
        }
    };

    private final WeakReference<BlockMenu> menu;
    private final Map<C, Integer> counts;
    final List<C> functional;
    final int speed;

    CardSnapshot(BlockMenu menu, int[] slots, IntFunction<C> read, Function<C, Integer> acceleration) {
        this.menu = new WeakReference<>(menu);
        Map<C, Integer> cards = new HashMap<>();
        for (int slot : slots) {
            C card = read.apply(slot);
            if (card != null) cards.merge(card, 1, Integer::sum);
        }
        counts = Collections.unmodifiableMap(cards);
        List<C> actions = new ArrayList<>();
        int sum = 0;
        for (var entry : cards.entrySet()) {
            Integer multiplier = acceleration.apply(entry.getKey());
            if (multiplier == null) actions.addAll(Collections.nCopies(entry.getValue(), entry.getKey()));
            else sum += multiplier * entry.getValue();
        }
        functional = List.copyOf(actions);
        speed = sum;
    }

    BlockMenu menu() {
        return menu.get();
    }

    @Override
    public Set<Entry<C, Integer>> entrySet() {
        return counts.entrySet();
    }
}
