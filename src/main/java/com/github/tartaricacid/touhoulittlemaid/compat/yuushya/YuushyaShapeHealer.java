package com.github.tartaricacid.touhoulittlemaid.compat.yuushya;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
/**
 * yuushya 的「指示框比模型大一圈 / 错位」的<b>自愈补丁</b>。
 *
 * <h2>它在修什么</h2>
 * <p>yuushya 的轮廓形状是一条与模型无关的独立数据链（详见 {@code docs_dev/05}）：</p>
 * <pre>
 * assets/yuushya/collision/*.json
 *   -&gt; CollisionFileReader.readAllCollision()
 *   -&gt; YuushyaBlockFactory.GLOBAL : Map&lt;Integer, VoxelShape&gt;   // 键是「全局方块状态 id」
 *   -&gt; BlockWithClassType#getShape(...) 的 voxelShapeCache      // 逐状态永久缓存
 * </pre>
 * <p>{@code getShape} 在表里查不到时<b>兜底返回整方块</b>并把结果永久写进 {@code voxelShapeCache}。
 * 于是只要 {@code Block.getId(state)} 在运行期变成了另一个值（实测会从 558263 变成 558093，
 * 差 170，同一个状态实例、同一张 static final 表），GLOBAL 就整体查不到，兜底生效，
 * 该状态从此永远是一个 1×1×1 的框 —— 正是「大一圈、错位」，也是「碰撞箱异常、被拉回」的来源。</p>
 *
 * <h2>为什么不再调 readAllCollision()</h2>
 * <p>它会把 4312 个模型重新解析 variant、重新构建 17 万个 {@code VoxelShape}，实测一次要
 * 十几秒，而且卡在渲染线程上。可形状本身并没有变，变掉的只是 GLOBAL 的<b>键</b>。</p>
 * <p>所以这里在起步时按当时的 id 从 GLOBAL 抄一份「模型 -&gt; (状态, 形状)」索引（形状对象
 * 只引用，不重算），然后把索引<b>直接灌进</b>各方块的 {@code voxelShapeCache} —— 那张表的键是
 * {@code BlockState} 本身，与 id 无关。灌完之后 {@code getShape} 直接命中缓存，连
 * {@code Block.getId} 都走不到，所以 id 再漂也影响不了轮廓，也没有任何救火耗时。</p>
 * <p>万一索引不可信（抽样与 yuushya 自己的 {@code getVoxelShape} 对不上、或 GLOBAL 当时还没铺好），
 * 才退回 {@code readAllCollision()} 这条慢路，慢路跑完再重新建索引并灌一次。</p>
 *
 * <h2>为什么还要「检测 id」</h2>
 * <p>索引没建起来之前、以及索引没覆盖到的少数状态，仍然靠 GLOBAL 的 id 查表。所以每 40 tick
 * 看一次某个 yuushya 方块默认状态的 id：没变就什么都不做（一次哈希查表），变了就把 GLOBAL
 * 的键按当前 id 重贴一遍（毫秒级），顺带留一条现场日志。</p>
 *
 * <p>全部动作都在 {@code try/catch Throwable} 里，yuushya 缺席 / 改名 / 字段变化时
 * 只打一条 warn 然后永久停用，绝不影响本体。</p>
 */
public final class YuushyaShapeHealer {
    private static final String MOD_ID = "yuushya";
    private static final String READER = "com.yuushya.collision.CollisionFileReader";
    private static final String ITEM_CLASS = "com.yuushya.collision.data.CollisionItem";
    private static final String MODEL_UTILS = "com.yuushya.utils.YuushyaModelUtils";
    private static final String FACTORY = "com.yuushya.block.YuushyaBlockFactory";
    private static final int CHECK_INTERVAL = 40;
    /** 每这么多个模型抽一个，与 yuushya 自己的 {@code getVoxelShape} 比对，确认索引没被污染。 */
    private static final int VERIFY_EVERY = 89;
    /** 用来观察 id 是否漂移的方块（yuushya 自有、且带碰撞 json）。 */
    private static final String WATCH = "yuushya:side_slab_a_acacia_blindwall";
    private static int countdown = CHECK_INTERVAL;
    private static int lastId = Integer.MIN_VALUE;
    private static int lastTableSize = -1;
    private static boolean disabled = false;
    private static int healCount = 0;
    /** {@code -Dfuto.yuushya.healtest=true}：启动后强制修一次，用来验证修复路径真的可用。 */
    private static final boolean healTest = Boolean.getBoolean("futo.yuushya.healtest");
    /** {@code -Dfuto.yuushya.heal.fast=false}：禁用快路，退回 readAllCollision()，用于 A/B 计时。 */
    private static final boolean fastEnabled =
            !"false".equals(System.getProperty("futo.yuushya.heal.fast"));
    /** 「模型 -&gt; (状态列表, 形状)」索引，与方块状态 id 无关；null 表示还没能建起来。 */
    private static List<ShapeEntry> index;
    /** 索引是否可信：抽样与 yuushya 自己的 {@code getVoxelShape} 全部一致。 */
    private static boolean indexTrusted = false;
    /** 是否已把索引灌进各方块的 {@code voxelShapeCache}。 */
    private static boolean installed = false;
    private static Method mnReadAllCollision;
    private static Method mnGetShapes;
    private static Method mnGetCollisionMap;
    private static Method mnGetVoxelShape;
    private static Method mnStatesFromVariant;
    private static final Map<String, Field> FIELDS = new HashMap<>();
    private static final Map<Class<?>, Field> SHAPE_CACHE_FIELDS = new HashMap<>();
    private YuushyaShapeHealer() {
    }
    /** 每 tick 调用（客户端与服务端都会调）；内部自己节流。 */
    public static synchronized void tick() {
        if (disabled || !FabricLoader.getInstance().isModLoaded(MOD_ID)) {
            return;
        }
        if (--countdown > 0) {
            return;
        }
        countdown = CHECK_INTERVAL;
        try {
            BlockState state = watchState();
            if (state == null) {
                disabled = true;
                TouhouLittleMaid.LOGGER.info(
                        "[Futo] yuushya shape watch disabled: {} is not registered", WATCH);
                return;
            }
            ensureIndex();
            int id = Block.getId(state);
            if (lastId == Integer.MIN_VALUE) {
                lastId = id;
                lastTableSize = tableSize();
                // 只打一次：确认补丁真的挂上了，以及现场能读到基准 id 与索引状态
                TouhouLittleMaid.LOGGER.info(
                        "[Futo] yuushya shape watch armed: state={} id={} table={} index={} installed={}",
                        state, id, lastTableSize, index == null ? -1 : index.size(), installed);
                return;
            }
            if (id == lastId) {
                if (healTest && healCount == 0) {
                    // 自测：假装 id 漂过，强制走一次与生产完全相同的修复路径
                    lastId = Integer.MIN_VALUE + 1;
                    TouhouLittleMaid.LOGGER.info("[Futo] yuushya healer self-test: forcing one heal");
                } else {
                    return;
                }
            }
            heal(id);
        } catch (Throwable t) {
            disabled = true;
            TouhouLittleMaid.LOGGER.warn("[Futo] yuushya shape healer disabled: {}", t.toString());
        }
    }
    /** id 漂了：快路只重贴键（毫秒），慢路才让 yuushya 重算全部形状（十几秒）。 */
    private static void heal(int id) {
        boolean fast = fastEnabled && indexTrusted && index != null && !index.isEmpty();
        TouhouLittleMaid.LOGGER.warn("[Futo] yuushya block state id moved {} -> {} (table {}), "
                        + "{} yuushya collision shapes; without this the outline of every affected block "
                        + "stays a full cube", lastId, id, lastTableSize,
                fast ? "re-labelling cached" : "re-building");
        lastId = id;
        long start = System.nanoTime();
        if (fast) {
            int keys = relabel();
            long relabelled = System.nanoTime();
            lastTableSize = tableSize();
            healCount++;
            TouhouLittleMaid.LOGGER.info("[Futo] yuushya shapes healed (fast path: {} keys re-labelled in "
                            + "{} ms, per-block caches kept, table now {}, run #{})",
                    keys, (relabelled - start) / 1_000_000L, lastTableSize, healCount);
            return;
        }
        readAllCollision();
        long reloaded = System.nanoTime();
        int cleared = clearBlockCaches();
        long clearedAt = System.nanoTime();
        index = null;
        indexTrusted = false;
        installed = false;
        buildIndex();
        int written = installIndex();
        long finished = System.nanoTime();
        lastTableSize = tableSize();
        healCount++;
        TouhouLittleMaid.LOGGER.info("[Futo] yuushya shapes healed (slow path: readAllCollision {} ms, "
                        + "{} caches cleared in {} ms, reindexed+installed {} states in {} ms, "
                        + "table now {}, run #{})",
                (reloaded - start) / 1_000_000L, cleared, (clearedAt - reloaded) / 1_000_000L,
                written, (finished - clearedAt) / 1_000_000L, lastTableSize, healCount);
    }
    /** 建索引并把结果灌进各方块的缓存；表还没铺好就下次再看。 */
    private static void ensureIndex() {
        if (index != null) {
            return;
        }
        buildIndex();
        if (index == null || !indexTrusted) {
            return;
        }
        long start = System.nanoTime();
        int written = installIndex();
        if (written > 0) {
            TouhouLittleMaid.LOGGER.info("[Futo] yuushya shape caches pre-filled: {} states in {} blocks "
                            + "({} ms); from now on a yuushya outline no longer depends on BlockState ids",
                    written, prefilledBlocks, (System.nanoTime() - start) / 1_000_000L);
        }
    }
    /**
     * 按当时的 id 从 GLOBAL 抄一份「模型 -&gt; (状态, 形状)」索引。
     * 形状对象只引用，不重算；索引建好后与 id 无关。
     */
    private static void buildIndex() {
        if (index != null) {
            return;
        }
        Map<Integer, VoxelShape> global = voxelShapes();
        Map<String, ?> collisions = collisionMap();
        if (global == null || global.isEmpty() || collisions == null) {
            // 表还没铺好（客户端在 CLIENT_STARTED 之后才铺），下次再看
            return;
        }
        long start = System.nanoTime();
        List<ShapeEntry> built = new ArrayList<>(collisions.size() * 4);
        int models = 0;
        int missed = 0;
        int variantErrors = 0;
        int sampled = 0;
        int mismatched = 0;
        for (Map.Entry<String, ?> item : collisions.entrySet()) {
            Block block = blockOf(item.getKey());
            List<?> list = modelsOf(item.getValue());
            if (block == null || list == null) {
                continue;
            }
            for (Object model : list) {
                models++;
                List<BlockState> states = statesOf(block, model);
                if (states == null || states.isEmpty()) {
                    variantErrors++;
                    continue;
                }
                VoxelShape shape = null;
                for (BlockState state : states) {
                    shape = global.get(Block.getId(state));
                    if (shape != null) {
                        break;
                    }
                }
                if (shape == null) {
                    missed++;
                    continue;
                }
                if (models % VERIFY_EVERY == 0) {
                    VoxelShape expected = expectedShape(model);
                    if (expected != null) {
                        sampled++;
                        if (!sameBoxes(shape, expected)) {
                            mismatched++;
                        }
                    }
                }
                built.add(new ShapeEntry(states, shape));
            }
        }
        if (built.isEmpty()) {
            return;
        }
        index = built;
        indexTrusted = fastEnabled && sampled > 0 && mismatched == 0;
        TouhouLittleMaid.LOGGER.info("[Futo] yuushya shape index built: models={} indexed={} missed={} "
                        + "variantErrors={} sampled={} mismatched={} trusted={} ({} ms)",
                models, built.size(), missed, variantErrors, sampled, mismatched, indexTrusted,
                (System.nanoTime() - start) / 1_000_000L);
    }
    /** 索引里能覆盖到的方块数（只用于日志）。 */
    private static int prefilledBlocks;
    /** 把索引灌进每个 yuushya 方块的 {@code voxelShapeCache}：键是 BlockState，与 id 无关。 */
    private static int installIndex() {
        prefilledBlocks = 0;
        if (index == null || !indexTrusted) {
            return 0;
        }
        Map<Block, Map<BlockState, VoxelShape>> caches = new HashMap<>();
        int written = 0;
        for (ShapeEntry entry : index) {
            for (BlockState state : entry.states) {
                Block block = state.getBlock();
                Map<BlockState, VoxelShape> cache = caches.get(block);
                if (cache == null) {
                    cache = shapeCache(block);
                    if (cache == null) {
                        continue;
                    }
                    caches.put(block, cache);
                    prefilledBlocks++;
                }
                cache.put(state, entry.shape);
                written++;
            }
        }
        installed = written > 0;
        return written;
    }
    /** 把 GLOBAL 的键从旧 id 换成当前 id，值（VoxelShape）直接复用，一个形状都不重算。 */
    private static int relabel() {
        Map<Integer, VoxelShape> global = voxelShapes();
        if (global == null || index == null) {
            return 0;
        }
        Map<Integer, VoxelShape> fresh = new HashMap<>(index.size() * 48);
        for (ShapeEntry entry : index) {
            for (BlockState state : entry.states) {
                fresh.put(Block.getId(state), entry.shape);
            }
        }
        // 先原地覆盖再删旧键：不先 clear，免得别的线程在这中间读到空表而把兜底整方块缓存下来
        global.putAll(fresh);
        if (global.size() > fresh.size()) {
            List<Integer> stale = new ArrayList<>();
            for (Integer key : global.keySet()) {
                if (!fresh.containsKey(key)) {
                    stale.add(key);
                }
            }
            for (Integer key : stale) {
                global.remove(key);
            }
        }
        return fresh.size();
    }
    private static void readAllCollision() {
        try {
            resolve();
            mnReadAllCollision.invoke(null);
        } catch (Throwable t) {
            TouhouLittleMaid.LOGGER.warn("[Futo] yuushya readAllCollision failed: {}", t.toString());
        }
    }
    /** 清掉所有 yuushya 方块的 {@code voxelShapeCache}，让被兜底污染的条目重新解析。 */
    private static int clearBlockCaches() {
        int cleared = 0;
        for (ResourceLocation id : Registry.BLOCK.keySet()) {
            if (!MOD_ID.equals(id.getNamespace())) {
                continue;
            }
            try {
                Map<BlockState, VoxelShape> cache = shapeCache(Registry.BLOCK.get(id));
                if (cache != null && !cache.isEmpty()) {
                    cache.clear();
                    cleared++;
                }
            } catch (Throwable ignored) {
                // 单个方块失败不影响其它方块
            }
        }
        return cleared;
    }
    private static Block blockOf(String key) {
        ResourceLocation id = ResourceLocation.tryParse(key);
        if (id == null || !Registry.BLOCK.containsKey(id)) {
            return null;
        }
        return Registry.BLOCK.get(id);
    }
    private static List<?> modelsOf(Object collisionItem) {
        Object list = readField(collisionItem, "blockstates");
        return list instanceof List<?> l ? l : null;
    }
    private static List<BlockState> statesOf(Block block, Object model) {
        Object variant = readField(model, "variant");
        if (!(variant instanceof String text)) {
            return null;
        }
        try {
            resolve();
            Object result = mnStatesFromVariant.invoke(null, block, text);
            if (result instanceof List<?> list) {
                List<BlockState> states = new ArrayList<>(list.size());
                for (Object o : list) {
                    if (o instanceof BlockState state) {
                        states.add(state);
                    }
                }
                return states;
            }
        } catch (Throwable ignored) {
            // 单个模型解析失败不影响其它模型
        }
        return null;
    }
    private static VoxelShape expectedShape(Object model) {
        try {
            resolve();
            Object shape = mnGetVoxelShape.invoke(null, model);
            return shape instanceof VoxelShape vs ? vs : null;
        } catch (Throwable t) {
            return null;
        }
    }
    private static boolean sameBoxes(VoxelShape a, VoxelShape b) {
        if (a == null || b == null) {
            return false;
        }
        return a.isEmpty() == b.isEmpty() && a.toAabbs().equals(b.toAabbs());
    }
    private static Object readField(Object owner, String name) {
        if (owner == null) {
            return null;
        }
        Class<?> type = owner.getClass();
        String key = type.getName() + '#' + name;
        try {
            Field field = FIELDS.get(key);
            if (field == null) {
                field = type.getDeclaredField(name);
                field.setAccessible(true);
                FIELDS.put(key, field);
            }
            return field.get(owner);
        } catch (Throwable t) {
            return null;
        }
    }
    @SuppressWarnings("unchecked")
    private static Map<BlockState, VoxelShape> shapeCache(Block block) {
        Field field = shapeCacheField(block.getClass());
        if (field == null) {
            return null;
        }
        try {
            Object value = field.get(block);
            return value instanceof Map<?, ?> map ? (Map<BlockState, VoxelShape>) map : null;
        } catch (Throwable t) {
            return null;
        }
    }
    private static Field shapeCacheField(Class<?> type) {
        if (SHAPE_CACHE_FIELDS.containsKey(type)) {
            // null 也缓存，避免反复反射失败
            return SHAPE_CACHE_FIELDS.get(type);
        }
        Field found = findField(type, "voxelShapeCache");
        if (found != null) {
            found.setAccessible(true);
        }
        SHAPE_CACHE_FIELDS.put(type, found);
        return found;
    }
    private static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // 往父类找
            }
        }
        return null;
    }
    private static void resolve() throws ReflectiveOperationException {
        if (mnGetShapes != null) {
            return;
        }
        Class<?> reader = Class.forName(READER);
        Class<?> factory = Class.forName(FACTORY);
        Class<?> model = Class.forName(ITEM_CLASS + "$Model");
        Method readAll = reader.getMethod("readAllCollision");
        Method shapes = factory.getMethod("getYuushyaVoxelShapes");
        Method collisions = reader.getMethod("getCollisionMap");
        Method voxelShape = reader.getMethod("getVoxelShape", model);
        Method variants = Class.forName(MODEL_UTILS)
                .getMethod("getBlockStateFromVariantString", Block.class, String.class);
        mnReadAllCollision = readAll;
        mnGetShapes = shapes;
        mnGetCollisionMap = collisions;
        mnGetVoxelShape = voxelShape;
        mnStatesFromVariant = variants;
    }
    @SuppressWarnings("unchecked")
    private static Map<Integer, VoxelShape> voxelShapes() {
        try {
            resolve();
            Object map = mnGetShapes.invoke(null);
            return map instanceof Map<?, ?> m ? (Map<Integer, VoxelShape>) m : null;
        } catch (Throwable t) {
            return null;
        }
    }
    @SuppressWarnings("unchecked")
    private static Map<String, ?> collisionMap() {
        try {
            resolve();
            Object map = mnGetCollisionMap.invoke(null);
            return map instanceof Map<?, ?> m ? (Map<String, ?>) m : null;
        } catch (Throwable t) {
            return null;
        }
    }
    private static BlockState watchState() {
        ResourceLocation key = ResourceLocation.tryParse(WATCH);
        if (key == null || !Registry.BLOCK.containsKey(key)) {
            return null;
        }
        Block block = Registry.BLOCK.get(key);
        List<BlockState> states = List.copyOf(block.getStateDefinition().getPossibleStates());
        return states.isEmpty() ? null : states.get(0);
    }
    private static int tableSize() {
        Map<Integer, VoxelShape> global = voxelShapes();
        return global == null ? -1 : global.size();
    }
    /** 一个模型：它覆盖的所有状态，以及它们的形状（形状对象就是 yuushya 自己那几个实例）。 */
    private static final class ShapeEntry {
        private final List<BlockState> states;
        private final VoxelShape shape;
        private ShapeEntry(List<BlockState> states, VoxelShape shape) {
            this.states = states;
            this.shape = shape;
        }
    }
}
