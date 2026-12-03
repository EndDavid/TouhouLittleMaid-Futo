package com.github.tartaricacid.touhoulittlemaid;

import com.github.tartaricacid.touhoulittlemaid.command.MaidCommand;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import com.github.tartaricacid.touhoulittlemaid.init.InitItems;
import com.github.tartaricacid.touhoulittlemaid.init.InitMenu;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import net.fabricmc.api.ModInitializer;

/**
 * Touhou Little Maid: Futo —— Fabric 1.18.2 移植版主入口。
 *
 * <p>初始化顺序有依赖关系，不要随意调整：</p>
 * <ol>
 *     <li>{@code InitSounds} / {@code InitEntities} / {@code InitItems} / {@code InitMenu}：
 *         纯注册，彼此之间只有「实体 → 刷怪蛋」「实体 → 菜单」这类单向依赖；</li>
 *     <li>配置注册：必须早于任何读取配置的代码；</li>
 *     <li>{@code TaskManager} / {@code BackpackManager}：女仆实体的同步数据默认值与
 *         存档读取都会查这两张表，因此必须早于任何女仆被创建；</li>
 *     <li>{@code MaidCommand}：命令注册，顺序无关。</li>
 * </ol>
 */
public final class TouhouLittleMaidFuto implements ModInitializer {
    @Override
    public void onInitialize() {
        InitSounds.init();
        InitEntities.init();
        // 战利品函数：魂符发放时把领取者 UUID 写进物品。普通注册表，顺序不敏感，
        // 但要在任何战利品表（数据包）被解析之前完成。
        com.github.tartaricacid.touhoulittlemaid.init.InitLootFunction.init();
        // 方块 / 方块实体必须在物品之前：ItemMaidBeacon 的构造器要读 InitBlocks.MAID_BEACON
        com.github.tartaricacid.touhoulittlemaid.init.InitBlocks.init();
        // 兴趣点必须晚于方块注册（状态集合是从已注册方块枚举出来的）
        com.github.tartaricacid.touhoulittlemaid.init.InitPoi.init();
        InitItems.init();
        // 三个自定义附魔（滞弹 / 速弹 / 末影之末）。它们的 canEnchant 要 instanceof
        // ItemHakureiGohei，所以必须晚于 InitItems —— 类字面量会在类初始化时解析。
        com.github.tartaricacid.touhoulittlemaid.init.InitEnchantments.init();
        // 饰品登记表：必须晚于物品注册（它按物品实例建立「物品 → 行为」映射），
        // 但必须早于任何女仆被创建 —— BaubleItemHandler 在读档 / 换物时会查它。
        com.github.tartaricacid.touhoulittlemaid.item.bauble.BaubleManager.init();
        // 「什么算箱子」登记表：隙间饰品每 100 tick 会查一次，
        // 同样必须早于任何女仆 tick（放在这里是为了与 BaubleManager 相邻，便于对照）。
        com.github.tartaricacid.touhoulittlemaid.inventory.chest.ChestManager.init();
        InitMenu.init();

        // 注册配置。这两行与上游逐字相同：ModLoadingContext 是本项目的 Forge 兼容层，
        // 内部直接转发给 Forge Config API Port 的 net.minecraftforge.api.ModLoadingContext。
        // 不要改回直接调用 FCAP：那样上游文件搬过来时又会出现“两套注册路径”。
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(
                net.minecraftforge.fml.config.ModConfig.Type.COMMON,
                com.github.tartaricacid.touhoulittlemaid.config.GeneralConfig.init());
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(
                net.minecraftforge.fml.config.ModConfig.Type.SERVER,
                com.github.tartaricacid.touhoulittlemaid.config.ServerConfig.init());

        // 配置加载 / 重载的时刻。Forge Config API Port 把 Forge 的 ModConfigEvent 搬成了
        // Fabric 事件（LOADING / RELOADING），这里接上它 —— 见 ConfigLifecycleEvents 的类注释。
        com.github.tartaricacid.touhoulittlemaid.event.ConfigLifecycleEvents.init();

        // 角色设定（config/touhou_little_maid/settings + 模型包里的 settings/*.yml）。
        // 必须在配置注册之后：AvailableSites.readSites() 已经在 AIConfig.init 里跑过，
        // 而设定文件的扫描只依赖文件系统，越早越好 —— 女仆一被创建就可能要查它。
        com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.SettingReader.reloadSettings();

        // 判据触发器必须在任何数据包（进度 JSON）被解析之前注册，
        // 否则 grant_book_on_first_join 里的自定义触发器会被当成「未知判据」而整条进度不加载。
        com.github.tartaricacid.touhoulittlemaid.init.InitTrigger.init();

        // 工作模式注册表（idle / attack …），必须在任何女仆实体创建之前就绪：
        // EntityMaid 的同步数据默认值与存档读取都会查这张表
        TaskManager.init();
        com.github.tartaricacid.touhoulittlemaid.entity.ai.fishing.FishingTypeManager.init();
        // maid meals (work meal / heal meal), see MaidMealManager
        com.github.tartaricacid.touhoulittlemaid.entity.task.meal.MaidMealManager.init();


        // 「什么算方块类食物」登记表（蛋糕 + 各 compat）。
        // 必须早于任何女仆创建 —— 女仆的 WORK 行为里有两条行为会遍历它，
        // 列表空的话它们只是空转（不会崩），但「女仆不吃东西」很难自诊。
        com.github.tartaricacid.touhoulittlemaid.entity.ai.edible.MaidEdibleBlockManager.init();
        // 背包注册表（empty 等），同样必须早于任何女仆创建
        BackpackManager.init();

        // 帕秋莉手册兼容：注册祭坛多方块 + 客户端「点侧边栏开书」监听。
        // 未安装 Patchouli 时本方法内部直接返回，不会加载任何 vazkii.patchouli 类型。
        com.github.tartaricacid.touhoulittlemaid.compat.patchouli.PatchouliCompat.init();

        // 网络包：GUI 里切换居家 / 拾取时，由服务端写入同步数据
        com.github.tartaricacid.touhoulittlemaid.network.MaidConfigPacket.initServer();
        // 网络包：神社庭灯（选效果 / 溢出开关 / 存取的 C2S，打开界面的 S2C）
        com.github.tartaricacid.touhoulittlemaid.network.MaidBeaconPacket.initServer();
        // 网络包：女仆界面左侧的状态效果列表（客户端每 20 tick 拉一次，服务端现查现回）
        com.github.tartaricacid.touhoulittlemaid.network.MaidEffectPacket.initServer();
        // 「我在场」：空载荷 channel，唯一作用是让 Fabric 把本模组的存在通告给客户端。
        // 客户端据此判断服务端装没装本模组 —— 没装时隐藏创造模式页签（见 ServerPresence）。
        com.github.tartaricacid.touhoulittlemaid.network.ServerPresence.initServer();
        // 网络包：仆从铃绑定女仆（C2S，把女仆 UUID + 提示名写进主手那枚铃的 NBT）
        com.github.tartaricacid.touhoulittlemaid.network.ServantBellSetPacket.initServer();
        // 网络包：隙间（C2S：切换 I/O 方向 / 黑白名单、提交槽位配置后重开界面）
        com.github.tartaricacid.touhoulittlemaid.network.WirelessIOPacket.initServer();
        // 网络包：狐狸卷轴（S2C 发记录列表，C2S 把某条坐标钉到主手卷轴上）
        com.github.tartaricacid.touhoulittlemaid.network.FoxScrollPacket.initServer();
        // 网络包：棋盘（S2C 把局面交给客户端算女仆的走法，C2S 把结果交回服务端执行）
        com.github.tartaricacid.touhoulittlemaid.network.CChessToServerPacket.initServer();
        // 五子棋 / 国际象棋：同样是「客户端算、服务端执行」，各有自己的两个包
        com.github.tartaricacid.touhoulittlemaid.network.WChessToServerPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.GomokuToServerPacket.initServer();
        // 下扫帚：扫帚上 Shift 是下降（对齐 1.20.1），所以下车要单独一个键（默认 C）
        com.github.tartaricacid.touhoulittlemaid.network.DismountBroomPacket.initServer();
        // 模型切换器：C2S 保存模式列表（S2C 的「开界面」在客户端入口注册）
        com.github.tartaricacid.touhoulittlemaid.network.SaveSwitcherDataPacket.initServer();
        // 坐垫换肤：C2S 改写坐垫四个同步字段（S2C 的「开界面」在客户端入口注册）
        com.github.tartaricacid.touhoulittlemaid.network.ChairModelPacket.initServer();
        // AI 聊天：说话（C2S）、保存 / 请求设置（C2S）
        // 聊天气泡：注册「受伤弹 hurt 台词」的监听（台本本身是懒加载的）
        com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleManger.init();
        com.github.tartaricacid.touhoulittlemaid.network.SendUserChatPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.SaveMaidAIDataPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.GetMaidAIDataPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.GetMaidAIHistoryPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.ClearMaidAIChatHistoryPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.GetMaidAISettingPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.RegenerateAISettingPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.GetSiteListPacket.initServer();
        com.github.tartaricacid.touhoulittlemaid.network.SaveSitePacket.initServer();

        // 女仆位置留档：周期性记录，供仆从铃 / 小号处理「她在未加载区块」那一半。
        // 原版 1.18.2 没有实体卸载钩子，Fabric API 0.77 也没有对应事件，说明见该类注释。
        com.github.tartaricacid.touhoulittlemaid.event.MaidWorldDataTicker.initServer();

        // 灵力（Power）：死亡扣减、重生复制、脏数据向客户端同步。
        // P 点的唯一常规来源是女仆妖精（见 InitEntities.FAIRY），
        // 之前那个「女仆击杀掉 P 点」的临时入口已删除。
        com.github.tartaricacid.touhoulittlemaid.event.PowerEvents.init();
        // 抱着的女仆时拿鞍右击空气 = 放下（上游 CancelSaddleMaidEvent）
        com.github.tartaricacid.touhoulittlemaid.event.MaidSaddleEvents.init();
        // carried maid position: ticked from the vehicle side, see MaidCarryTicker
        com.github.tartaricacid.touhoulittlemaid.event.MaidCarryTicker.initServer();
        // 玩家登录时主动敲一次「首次登录送手册」判据（对应上游 EnterServerEvent）
        com.github.tartaricacid.touhoulittlemaid.event.EnterServerEvent.init();
        // 神社 / P 点塞进原版箱子战利品（上游的两条全局战利品修饰器）
        com.github.tartaricacid.touhoulittlemaid.event.ChestLootEvent.init();
        // 残局道具：数据包加载 + 塞进要塞图书馆 / 制图师小屋的箱子
        com.github.tartaricacid.touhoulittlemaid.datapack.BoardStateDataReload.init();
        com.github.tartaricacid.touhoulittlemaid.event.BoardStateLootEvent.init();
        // 女仆击杀记录：四条「挑战」进度（百人斩 / 三百只史莱姆 / 凋灵 / 末影龙）
        com.github.tartaricacid.touhoulittlemaid.event.MaidKillRecordEvent.init();

        // 合成表：帕秋莉手册的《记忆中的幻想乡》（touhou_little_maid:memorizable_gensokyo）
        com.github.tartaricacid.touhoulittlemaid.init.InitRecipes.init();

        // /tlm 管理命令（GUI 之外的批量修改 / 调试入口）
        MaidCommand.init();

        // 零食柜右键自检（仅 -Dfuto.snack.selftest=true 时装配，见 build.gradle 的 -PsnackSelftest）
        if (Boolean.getBoolean("futo.snack.selftest")) {
            com.github.tartaricacid.touhoulittlemaid.debug.SnackCabinetSelfTest.init();
        }
        // 祭坛「单件贡品被吞」自检（仅 -Dfuto.altar.selftest=true，见 build.gradle 的 -PaltarSelftest）
        if (Boolean.getBoolean("futo.altar.selftest")) {
            com.github.tartaricacid.touhoulittlemaid.debug.AltarSingleItemSelfTest.init();
        }
        // 扫帚「放地上一直响脚步声」自检（仅 -Dfuto.broom.selftest=true，见 build.gradle 的 -PbroomSelftest）
        if (Boolean.getBoolean("futo.broom.selftest")) {
            com.github.tartaricacid.touhoulittlemaid.debug.BroomSoundSelfTest.init();
        }
        // 载具黑名单标签是否真的被数据包加载（仅 -Dfuto.vehicle.tag.selftest=true，
        // 见 build.gradle 的 -PvehicleTagSelftest）。标签是数据，路径写错会静默失效
        if (Boolean.getBoolean("futo.vehicle.tag.selftest")) {
            com.github.tartaricacid.touhoulittlemaid.debug.VehicleTagSelfTest.init();
        }

        // yuushya 不完整方块指示框的临时探针（仅 -Dfuto.yuushya.probe=true，见 build.gradle 的 -PyuushyaProbe）
        if (Boolean.getBoolean("futo.yuushya.probe")) {
            com.github.tartaricacid.touhoulittlemaid.debug.YuushyaShapeProbe.init();
        }
        // yuushya 形状自愈：方块状态 id 被别的东西改掉时重铺碰撞形状表，
        // 否则 getShape 的「查不到就给整方块」会把轮廓永久污染成整个方块
        // （-Dfuto.yuushya.heal=false 可关掉）
        if (!"false".equals(System.getProperty("futo.yuushya.heal"))) {
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(
                    server -> com.github.tartaricacid.touhoulittlemaid.compat.yuushya
                            .YuushyaShapeHealer.tick());
        }

        TouhouLittleMaid.LOGGER.info("[Futo] Touhou Little Maid initialized.");
    }
}

