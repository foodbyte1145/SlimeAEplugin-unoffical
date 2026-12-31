package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.implementation.items.altar.AltarRecipe;
import io.github.thebusybiscuit.slimefun4.implementation.items.altar.AncientAltar;
import io.github.thebusybiscuit.slimefun4.libraries.dough.items.ItemStackSnapshot;
import java.util.Collections;
import java.util.List;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.wrappers.CraftCraftingBlock;
import me.ddggdd135.slimeae.api.wrappers.CraftCraftingBlockRecipe;
import me.ddggdd135.slimeae.integrations.NetworksExpansionIntegration;
import me.ddggdd135.slimeae.libs.gugulib.api.abstracts.AbstractMachineBlock;
import me.mrCookieSlime.Slimefun.Objects.SlimefunItem.abstractItems.AContainer;
import me.mrCookieSlime.Slimefun.Objects.SlimefunItem.abstractItems.MachineRecipe;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class RecipeInputsTest {
    private static ItemStack stone(int amount) {
        return new ItemStack(Material.STONE, amount) {
            @Override public boolean hasItemMeta() { return false; }
        };
    }

    private static ItemStack[] outputs(SlimefunItem machine, ItemStack... inputs) {
        // 用临时键测试 getOutputs，不触发依赖服务器的 RecipeType 注册。
        var previous = RecipeUtils.SUPPORTED_RECIPE_TYPES.put(null, machine);
        try {
            return RecipeUtils.getOutputs(null, inputs);
        } finally {
            if (previous == null) RecipeUtils.SUPPORTED_RECIPE_TYPES.remove(null);
            else RecipeUtils.SUPPORTED_RECIPE_TYPES.put(null, previous);
        }
    }

    @Test
    void comparesPositionsPadsWithNullAndReturnsFirstMatchRegardlessOfAmount() {
        var expected = new ItemStack[] {stone(5)};
        var other = new ItemStack[] {stone(1)};
        var recipes = List.of(
                new MachineRecipe(1, new ItemStack[] {null, stone(1)}, other),
                new MachineRecipe(1, new ItemStack[] {stone(1), new ItemStack(Material.AIR)}, other),
                new MachineRecipe(1, new ItemStack[] {stone(1), null}, expected),
                new MachineRecipe(1, new ItemStack[] {stone(5)}, other));
        var container = mock(AContainer.class);
        var machine = mock(AbstractMachineBlock.class);
        when(container.getMachineRecipes()).thenReturn(recipes);
        when(machine.getMachineRecipes()).thenReturn(recipes);
        assertSame(expected, outputs(container, stone(5)));
        assertSame(expected, outputs(machine, stone(5), null, null));
    }

    @Test
    void altarMatchesCatalystAtCenterAndKeepsOriginalOutput() {
        var altar = mock(AncientAltar.class);
        var recipe = mock(AltarRecipe.class);
        var ring = stone(1);
        var catalyst = mock(ItemStack.class);
        when(catalyst.getType()).thenReturn(Material.DIAMOND);
        var output = stone(2);
        when(altar.getRecipes()).thenReturn(List.of(recipe));
        when(recipe.getInput()).thenReturn(Collections.nCopies(8, ring));
        when(recipe.getCatalyst()).thenReturn(catalyst);
        when(recipe.getOutput()).thenReturn(output);
        var networks = mock(NetworksExpansionIntegration.class);
        try (var plugin = mockStatic(SlimeAEPlugin.class)) {
            plugin.when(SlimeAEPlugin::getNetworksExpansionIntegration).thenReturn(networks);
            var result = outputs(altar, ring, ring, ring, ring, catalyst, ring, ring, ring, ring, null);
            assertEquals(1, result.length);
            assertSame(output, result[0]);
        }
    }

    private static ItemStack[] infinityOutputs(CraftCraftingBlockRecipe recipe, ItemStack... inputs) {
        var machine = mock(SlimefunItem.class);
        try (var types = mockStatic(InfinityLibUtils.class);
                var blocks = mockConstruction(CraftCraftingBlock.class,
                        (block, context) -> when(block.getRecipes()).thenReturn(List.of(recipe)))) {
            types.when(() -> InfinityLibUtils.isCraftingBlock(machine)).thenReturn(true);
            return outputs(machine, inputs);
        }
    }

    @Test
    void infinityCopiesOnlyVisitedNonAirSlotsBeforeComparing() {
        var recipe = mock(CraftCraftingBlockRecipe.class);
        var first = spy(stone(1));
        var later = mock(ItemStack.class);
        when(recipe.recipe()).thenReturn(new ItemStack[] {null, first, later});
        assertEquals(0, infinityOutputs(recipe, null, new ItemStack(Material.DIRT)).length);
        verify(first).hasItemMeta();
        verifyNoInteractions(later);
        verify(recipe, never()).output();
    }

    @Test
    void infinityReturnsIndependentBukkitCopyOfOutputSnapshot() {
        var recipe = mock(CraftCraftingBlockRecipe.class);
        var output = mock(ItemStackSnapshot.class);
        when(output.getType()).thenReturn(Material.DIAMOND);
        when(output.getAmount()).thenReturn(4);
        when(recipe.recipe()).thenReturn(new ItemStack[] {null});
        when(recipe.output()).thenReturn(output);
        var result = infinityOutputs(recipe);
        assertEquals(1, result.length);
        assertEquals(ItemStack.class, result[0].getClass());
        assertEquals(Material.DIAMOND, result[0].getType());
        assertEquals(4, result[0].getAmount());
    }
}
