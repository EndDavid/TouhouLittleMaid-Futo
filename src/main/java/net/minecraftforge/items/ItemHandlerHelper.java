package net.minecraftforge.items;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * 物品栏操作工具，等价 Forge {@code ItemHandlerHelper}。
 */
public final class ItemHandlerHelper {
    private ItemHandlerHelper() {
    }

    /**
     * 把物品塞进整个物品栏，<b>优先堆叠到已有同类物品上</b>，返回剩余部分。
     *
     * <p>这是上游 `pickupItem` 使用的入口，语义与 Forge 一致：
     * 两轮扫描 —— 先填同类堆叠，再填空槽。</p>
     */
    @NotNull
    public static ItemStack insertItemStacked(IItemHandler inventory, @NotNull ItemStack stack, boolean simulate) {
        if (inventory == null || stack.isEmpty()) {
            return stack;
        }
        if (!stack.isStackable()) {
            return insertItem(inventory, stack, simulate);
        }
        ItemStack remaining = stack.copy();
        // 第一轮：堆叠到已有的同类槽位
        for (int i = 0; i < inventory.getSlots(); i++) {
            ItemStack slot = inventory.getStackInSlot(i);
            if (slot.isEmpty() || !ItemStack.isSameItemSameTags(slot, remaining)) {
                continue;
            }
            remaining = inventory.insertItem(i, remaining, simulate);
            if (remaining.isEmpty()) {
                return ItemStack.EMPTY;
            }
        }
        // 第二轮：放进空槽位
        return insertItem(inventory, remaining, simulate);
    }

    /**
     * 按槽位顺序插入（不合并堆叠），返回剩余部分。
     */
    @NotNull
    public static ItemStack insertItem(IItemHandler dest, @NotNull ItemStack stack, boolean simulate) {
        if (dest == null || stack.isEmpty()) {
            return stack;
        }
        for (int i = 0; i < dest.getSlots(); i++) {
            stack = dest.insertItem(i, stack, simulate);
            if (stack.isEmpty()) {
                return ItemStack.EMPTY;
            }
        }
        return stack;
    }

    /**
     * 两个物品是否可堆叠（同物品 + 同 NBT + 都未损坏）。
     */
    public static boolean canItemStacksStack(@NotNull ItemStack a, @NotNull ItemStack b) {
        if (a.isEmpty() || !a.is(b.getItem())) {
            return false;
        }
        return ItemStack.isSameItemSameTags(a, b);
    }

    /**
     * 按指定数量复制一份物品，等价 Forge {@code ItemHandlerHelper#copyStackWithSize}。
     *
     * <p><b>必须真的复制，不能因为「数量相同」就返回原件。</b> Forge 的字节码是
     * {size == 0 -> EMPTY; 否则 copy().setCount(size)}，一律 {@code copy()} 。
     * 曾经这里多了一个 {@code stack.getCount() == size} 的「省一次复制」分支，
     * 直接让祭坛 / 神社丢贡品：两边都是 {@code copyStackWithSize(hand, 1)} 紧跟
     * {@code hand.shrink(1)}，手上只有 1 个时「副本」就是手上那个对象本身，
     * {@code shrink} 把它一起清成了数量 0 —— 贡品凭空消失。
     * 手上有 2 个以上时数量不同，走的是真复制，所以只有「1 个」会中招。
     * 回归自检：{@code gradlew runServer -PaltarSelftest}。</p>
     *
     * <p>与 Forge 唯一的差别：传入空栈时这里直接返回 {@link ItemStack#EMPTY}，而 Forge 会走
     * {@code copy()} 得到一个物品为 air、数量非 0 的栈（{@code isEmpty()} 仍为 true，行为等价）。</p>
     */
    @NotNull
    public static ItemStack copyStackWithSize(@NotNull ItemStack stack, int size) {
        if (size <= 0 || stack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack copy = stack.copy();
        copy.setCount(size);
        return copy;
    }

    /**
     * 把物品交给玩家：先塞背包，塞不下就掉在脚边，等价 Forge {@code ItemHandlerHelper#giveItemToPlayer}。
     *
     * <p>签名保留 {@code Player}，是为了和上游调用点一一对应；
     * 原版 {@code Inventory#add} 已经是「先填同类堆叠、再填空槽」的语义。</p>
     */
    public static void giveItemToPlayer(Player player, @NotNull ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        ItemStack remaining = stack.copy();
        if (!player.getInventory().add(remaining) && !remaining.isEmpty()) {
            player.drop(remaining, false);
        }
    }
}
