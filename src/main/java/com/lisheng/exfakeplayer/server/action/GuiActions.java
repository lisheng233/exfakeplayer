package com.lisheng.exfakeplayer.server.action;

import com.lisheng.exfakeplayer.api.ActionResult;
import com.lisheng.exfakeplayer.server.FakePlayerController;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.network.protocol.game.ServerboundPlaceRecipePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * GUI 操作：通过真实的 ServerboundContainerClickPacket 走
 * ServerGamePacketListenerImpl#handleContainerClick -> AbstractContainerMenu#clicked 路径。
 * 支持原版全部菜单类型（物品栏、工作台、熔炉、箱子等），因为逻辑完全由原版菜单实现。
 */
public final class GuiActions {

    private final FakePlayerController controller;
    private final PlayerActions actions;
    @Nullable
    private BlockPos temporaryTablePos;

    GuiActions(FakePlayerController controller, PlayerActions actions) {
        this.controller = controller;
        this.actions = actions;
    }

    /**
     * 每 tick 检查：临时放置的工作台在菜单关闭后自动移除。
     */
    public void tick() {
        if (this.temporaryTablePos != null
                && !(player().containerMenu instanceof CraftingMenu)) {
            this.restoreTemporaryTable();
        }
    }

    private void restoreTemporaryTable() {
        if (this.temporaryTablePos == null) {
            return;
        }
        BlockPos pos = this.temporaryTablePos;
        this.temporaryTablePos = null;
        try {
            ServerPlayer player = player();
            if (player.level().getBlockState(pos).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE)) {
                player.level().setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            }
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private BlockPos findFreeTableSpot(ServerPlayer player) {
        for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos pos = player.blockPosition().relative(direction);
            if (player.level().getBlockState(pos).isAir()
                    && player.level().getBlockState(pos.above()).isAir()) {
                return pos.immutable();
            }
        }
        BlockPos above = player.blockPosition().above(2);
        if (player.level().getBlockState(above).isAir()) {
            return above;
        }
        return null;
    }

    private ServerPlayer player() {
        return this.controller.player();
    }

    public ActionResult openInventory() {
        ServerPlayer player = player();
        if (player.containerMenu instanceof net.minecraft.world.inventory.InventoryMenu) {
            return ActionResult.success("inventory already open");
        }
        ActionResult closed = this.actions.closeContainer();
        if (!closed.isOk()) {
            return closed;
        }
        return ActionResult.success("inventory open");
    }

    public ActionResult openCrafting() {
        ServerPlayer player = player();
        BlockPos tablePos = this.findFreeTableSpot(player);
        if (tablePos == null) {
            return ActionResult.failed("no free space around player to place a crafting table");
        }
        this.restoreTemporaryTable();
        try {
            // CraftingMenu.stillValid 会检查该位置存在工作台方块，因此临时放置一个，
            // 菜单关闭后自动恢复为空气（与真实玩家摆台子开界面等价）。
            player.level().setBlockAndUpdate(tablePos,
                    net.minecraft.world.level.block.Blocks.CRAFTING_TABLE.defaultBlockState());
            this.temporaryTablePos = tablePos;
            player.openMenu(new SimpleMenuProvider(
                    (id, inv, p) -> new CraftingMenu(id, inv,
                            net.minecraft.world.inventory.ContainerLevelAccess.create(player.level(), tablePos)),
                    Component.literal("Crafting")));
        } catch (Throwable t) {
            this.restoreTemporaryTable();
            return ActionResult.failed("failed to open crafting menu: " + t.getMessage());
        }
        this.controller.client().pump();
        return this.describeMenu("opened crafting menu (temporary table at " + tablePos.toShortString() + ")");
    }

    public ActionResult openBlock(BlockPos pos) {
        ServerPlayer player = player();
        String before = player.containerMenu.getClass().getName();
        int beforeId = player.containerMenu.containerId;
        ActionResult use = this.actions.useOn(pos, null);
        if (!use.isOk()) {
            return use;
        }
        var menu = player.containerMenu;
        // 同一菜单再次被打开时类名不变但 containerId 会变化；不能只看类名。
        boolean opened = menu != player.inventoryMenu
                && (menu.containerId != beforeId || !menu.getClass().getName().equals(before));
        if (!opened) {
            return ActionResult.failed("block at " + pos.toShortString() + " did not open a menu (it may not be a container)");
        }
        return this.describeMenu("opened menu from block " + pos.toShortString());
    }

    /**
     * 点击槽位。slotSpec 支持整数或 find:&lt;itemId&gt;。
     * mode: left/right/shift/throw/throw_all/pickupall/offhand/swap/swap:N/clone。
     */
    public ActionResult click(String slotSpec, @Nullable String mode) {
        ServerPlayer player = player();
        AbstractContainerMenu menu = player.containerMenu;
        int slot;
        if (slotSpec.startsWith("find:")) {
            String itemId = slotSpec.substring("find:".length());
            int found = this.findSlotInternal(itemId);
            if (found < 0) {
                return ActionResult.failed("item " + itemId + " not found in " + this.menuName(menu));
            }
            slot = found;
        } else {
            try {
                slot = Integer.parseInt(slotSpec);
            } catch (NumberFormatException e) {
                return ActionResult.failed("invalid slot: " + slotSpec);
            }
        }
        if (!menu.isValidSlotIndex(slot)) {
            return ActionResult.failed("slot " + slot + " is out of range for " + this.menuName(menu)
                    + " (0-" + (menu.slots.size() - 1) + ", or -999 to click outside/drop cursor)");
        }

        String clickMode = mode == null ? "left" : mode.toLowerCase();
        ContainerInput clickType;
        int button;
        switch (clickMode) {
            case "left", "pickup" -> {
                clickType = ContainerInput.PICKUP;
                button = 0;
            }
            case "right", "rclick" -> {
                clickType = ContainerInput.PICKUP;
                button = 1;
            }
            case "shift", "quickmove" -> {
                clickType = ContainerInput.QUICK_MOVE;
                button = 0;
            }
            case "throw", "q" -> {
                clickType = ContainerInput.THROW;
                button = 0;
            }
            case "throw_all", "q_all" -> {
                clickType = ContainerInput.THROW;
                button = 1;
            }
            case "pickupall", "double" -> {
                clickType = ContainerInput.PICKUP_ALL;
                button = 0;
            }
            case "offhand" -> {
                clickType = ContainerInput.SWAP;
                button = 40;
            }
            case "clone" -> {
                clickType = ContainerInput.CLONE;
                button = 0;
            }
            default -> {
                if (clickMode.startsWith("swap")) {
                    clickType = ContainerInput.SWAP;
                    button = 0;
                    int colon = clickMode.indexOf(':');
                    if (colon >= 0) {
                        try {
                            button = Integer.parseInt(clickMode.substring(colon + 1));
                        } catch (NumberFormatException e) {
                            return ActionResult.failed("invalid swap button: " + clickMode);
                        }
                    }
                    if (button < 0 || button > 40) {
                        return ActionResult.failed("swap button must be 0-8 or 40");
                    }
                } else {
                    return ActionResult.failed("unknown click mode: " + clickMode);
                }
            }
        }

        String before = this.describeSlot(menu, slot);
        String carriedBefore = this.describeStack(menu.getCarried());
        player.connection.handleContainerClick(this.clickPacket(menu, slot, button, clickType));
        this.controller.client().pump();
        AbstractContainerMenu after = player.containerMenu;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("menu", this.menuName(after));
        data.put("slot", slot);
        data.put("mode", clickMode);
        data.put("before", slot >= 0 ? before : "<cursor>");
        data.put("after", slot >= 0
                ? this.describeSlot(after, Math.min(slot, after.slots.size() - 1))
                : "<outside>");
        data.put("carriedBefore", carriedBefore);
        data.put("carried", this.describeStack(after.getCarried()));
        String where = slot == -999 ? "outside (cursor)" : "slot " + slot;
        return ActionResult.success("clicked " + where + " (" + clickMode + ") in " + this.menuName(after), data);
    }

    /**
     * GUI 拖拽（QUICK_CRAFT）：按住鼠标划过多个槽位分配光标物品。
     * slotsSpec 支持 "1,2,3" 与范围 "1-9"；mode: left/right/middle。
     * 协议：start(-999, stage0) -> 每个槽(stage1) -> end(-999, stage2)，button = stage | (type &lt;&lt; 2)。
     */
    public ActionResult drag(String slotsSpec, @Nullable String mode) {
        ServerPlayer player = player();
        AbstractContainerMenu menu = player.containerMenu;
        List<Integer> slots = new ArrayList<>();
        for (String part : slotsSpec.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int dash = trimmed.indexOf('-');
            if (dash > 0) {
                try {
                    int from = Integer.parseInt(trimmed.substring(0, dash));
                    int to = Integer.parseInt(trimmed.substring(dash + 1));
                    for (int i = Math.min(from, to); i <= Math.max(from, to); i++) {
                        slots.add(i);
                    }
                } catch (NumberFormatException ignored) {
                }
            } else {
                try {
                    slots.add(Integer.parseInt(trimmed));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (slots.isEmpty()) {
            return ActionResult.failed("no valid slots in '" + slotsSpec + "'");
        }
        if (menu.getCarried().isEmpty()) {
            return ActionResult.failed("cursor is empty: click a slot to pick up items first");
        }
        String normalized = mode == null ? "left" : mode.toLowerCase(java.util.Locale.ROOT);
        int type = switch (normalized) {
            case "right" -> 1;
            case "middle" -> 2;
            default -> 0;
        };
        this.sendQuickCraft(menu, -999, 0 | (type << 2));
        int applied = 0;
        for (int slot : slots) {
            if (slot < 0 || slot >= menu.slots.size()) {
                continue;
            }
            this.sendQuickCraft(menu, slot, 1 | (type << 2));
            applied++;
        }
        this.sendQuickCraft(menu, -999, 2 | (type << 2));
        this.controller.client().pump();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("slots", slots);
        data.put("mode", normalized);
        data.put("applied", applied);
        data.put("carried", this.describeStack(menu.getCarried()));
        return applied > 0
                ? ActionResult.success("dragged over " + applied + " slots (" + normalized + ")", data)
                : ActionResult.failed("no slots applied (menu has " + menu.slots.size() + " slots)");
    }

    private void sendQuickCraft(AbstractContainerMenu menu, int slot, int button) {
        player().connection.handleContainerClick(this.clickPacket(menu, slot, button, ContainerInput.QUICK_CRAFT));
    }

    /**
     * 26.3：ServerboundContainerClickPacket 携带 HashedStack（changedSlots 与 carriedItem）。
     * 这里发送空的变更表与空光标哈希；点击逻辑由服务端 Container#clicked 真实执行，
     * 之后的 broadcastChanges() 会把实际结果同步回模拟客户端。
     */
    private ServerboundContainerClickPacket clickPacket(AbstractContainerMenu menu, int slot, int button, ContainerInput input) {
        return new ServerboundContainerClickPacket(
                menu.containerId,
                menu.getStateId(),
                (short) slot,
                (byte) button,
                input,
                new Int2ObjectOpenHashMap<>(),
                HashedStack.EMPTY);
    }

    public ActionResult click(int slot, String mode) {
        return this.click(Integer.toString(slot), mode);
    }

    public ActionResult recipe(String recipeId, boolean shift) {
        ServerPlayer player = player();
        AbstractContainerMenu menu = player.containerMenu;
        if (!(menu instanceof RecipeBookMenu)) {
            return ActionResult.failed("current menu " + this.menuName(menu) + " does not support recipe placement");
        }
        Identifier id = Identifier.tryParse(recipeId);
        if (id == null) {
            return ActionResult.failed("invalid recipe id: " + recipeId);
        }
        // 26.3：配方放置数据包携带 RecipeDisplayId（而非 RecipeHolder），
        // 通过 RecipeManager#listDisplaysForRecipe 从配方 id 反查其展示条目。
        ResourceKey<Recipe<?>> key = ResourceKey.create(Registries.RECIPE, id);
        List<RecipeDisplayEntry> displays = new ArrayList<>();
        this.controller.server().getRecipeManager().listDisplaysForRecipe(key, displays::add);
        if (displays.isEmpty()) {
            return ActionResult.failed("unknown recipe (or no display): " + recipeId);
        }
        player.connection.handlePlaceRecipe(
                new ServerboundPlaceRecipePacket(menu.containerId, displays.get(0).id(), shift));
        this.controller.client().pump();
        return ActionResult.success("placed recipe " + recipeId + (shift ? " (shift)" : ""));
    }

    public ActionResult find(String itemId) {
        AbstractContainerMenu menu = player().containerMenu;
        int slot = this.findSlotInternal(itemId);
        if (slot < 0) {
            return ActionResult.failed("item " + itemId + " not found in " + this.menuName(menu));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("slot", slot);
        data.put("item", this.describeSlot(menu, slot));
        data.put("menu", this.menuName(menu));
        return ActionResult.success("found " + itemId + " at slot " + slot, data);
    }

    public ActionResult close() {
        ActionResult closed = this.actions.closeContainer();
        this.restoreTemporaryTable();
        return closed;
    }

    private int findSlotInternal(String itemId) {
        AbstractContainerMenu menu = player().containerMenu;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (id.equals(itemId)) {
                return i;
            }
        }
        return -1;
    }

    private ActionResult describeMenu(String prefix) {
        AbstractContainerMenu menu = player().containerMenu;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("menu", this.menuName(menu));
        data.put("containerId", menu.containerId);
        data.put("slots", menu.slots.size());
        data.put("screen", String.valueOf(this.controller.client().currentScreen()));
        return ActionResult.success(prefix + ": " + this.menuName(menu) + " (" + menu.slots.size() + " slots)", data);
    }

    private String menuName(AbstractContainerMenu menu) {
        return menu.getClass().getSimpleName() + "#" + menu.containerId;
    }

    private String describeSlot(AbstractContainerMenu menu, int slot) {
        if (slot < 0 || slot >= menu.slots.size()) {
            return "<invalid>";
        }
        return this.describeStack(menu.slots.get(slot).getItem());
    }

    private String describeStack(ItemStack stack) {
        if (stack.isEmpty()) {
            return "empty";
        }
        return stack.getCount() + "x " + BuiltInRegistries.ITEM.getKey(stack.getItem());
    }

    /**
     * 当前菜单全部非空槽位快照。
     */
    public List<Map<String, Object>> slots() {
        AbstractContainerMenu menu = player().containerMenu;
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("slot", i);
            entry.put("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            entry.put("count", stack.getCount());
            entry.put("damage", stack.getDamageValue());
            var customData = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
            if (customData != null) {
                entry.put("nbt", customData.copyTag().toString());
            }
            list.add(entry);
        }
        return list;
    }

    public Map<String, Object> menuSnapshot() {
        AbstractContainerMenu menu = player().containerMenu;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("menu", this.menuName(menu));
        data.put("containerId", menu.containerId);
        data.put("stateId", menu.getStateId());
        data.put("slots", menu.slots.size());
        data.put("carried", menu.getCarried().isEmpty() ? "empty"
                : menu.getCarried().getCount() + "x " + BuiltInRegistries.ITEM.getKey(menu.getCarried().getItem()));
        data.put("screen", String.valueOf(this.controller.client().currentScreen()));
        data.put("nonEmptySlots", this.slots());
        return data;
    }
}
