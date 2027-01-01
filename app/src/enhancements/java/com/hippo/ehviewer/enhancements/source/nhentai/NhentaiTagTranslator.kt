package com.hippo.ehviewer.enhancements.source.nhentai

import android.content.Context
import com.hippo.ehviewer.client.EhTagDatabase
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Chinese tag translator for nhentai.net grounded in EHWiki / EhTagTranslation conventions.
 *
 * Two-tier lookup:
 * 1. Live [EhTagDatabase] (40,000+ community EhTagTranslation / EHWiki Chinese entries):
 *    - Maps nhentai namespaces (`parody`, `character`, `artist`, `group`, `language`, `category`)
 *      to EH prefixes (`p:`, `c:`, `a:`, `g:`, `l:`, `r:`).
 *    - Because nhentai merges EH's `female`, `male`, `mixed`, and `other` tags into a single
 *      flat `"tag"` namespace, probes `f:` -> `m:` -> `x:` -> `o:` -> bare key in order.
 * 2. Built-in offline EHWiki Chinese dictionary (all namespaces, languages, categories, top
 *    parodies, and 300+ high-frequency nhentai tags) so Chinese translations work immediately
 *    even before [EhTagDatabase] finishes downloading or when offline.
 */
object NhentaiTagTranslator {

    private val dbUpdateTriggered = AtomicBoolean(false)

    @JvmStatic
    fun ensureDatabaseInitialized(context: Context) {
        try {
            if (EhTagDatabase.getInstance(context) == null && dbUpdateTriggered.compareAndSet(false, true)) {
                EhTagDatabase.update(context.applicationContext)
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Returns localized Chinese namespace display label (e.g. `"原作 (Parody)"`).
     */
    @JvmStatic
    fun formatNamespaceHeader(type: String, dbLookup: ((String) -> String?)? = null): String {
        val key = type.trim().lowercase(Locale.ROOT)
        val en = key.replaceFirstChar { it.uppercase(Locale.ROOT) }
        val zh = translateNamespace(key, dbLookup)
        return if (!zh.isNullOrBlank()) "$zh · $en" else en
    }

    @JvmStatic
    fun formatNamespaceHeader(context: Context, type: String): String {
        val db = safeGetDb(context)
        return formatNamespaceHeader(type, db?.let { d -> { k -> d.getTranslation(k) } })
    }

    @JvmStatic
    fun translateNamespace(type: String, dbLookup: ((String) -> String?)? = null): String? {
        val key = type.trim().lowercase(Locale.ROOT)
        val builtIn = NAMESPACE_ZH[key]
        if (builtIn != null) return builtIn
        if (dbLookup != null) {
            dbLookup("n:$key")?.takeIf { it.isNotBlank() }?.let { return cleanEhTranslation(it) }
        }
        return null
    }

    /**
     * Resolves the Chinese translation for a [NhentaiTag] using [EhTagDatabase] (when available)
     * plus the built-in EHWiki offline dictionary. Returns `null` if no translation exists.
     */
    @JvmStatic
    fun translateTag(context: Context, tag: NhentaiTag): String? {
        val db = safeGetDb(context)
        return translateTag(tag.type, tag.name, db?.let { d -> { k -> d.getTranslation(k) } })
    }

    /**
     * Pure-JVM testable lookup accepting an optional [dbLookup] function.
     */
    @JvmStatic
    fun translateTag(type: String, name: String, dbLookup: ((String) -> String?)? = null): String? {
        val cleanType = type.trim().lowercase(Locale.ROOT)
        val cleanName = name.trim().lowercase(Locale.ROOT)
        if (cleanName.isEmpty()) return null

        // 1. Query EhTagDatabase first when available for 40,000+ community EHWiki translations
        if (dbLookup != null) {
            val lookupKeys = buildEhLookupKeys(cleanType, cleanName)
            for (k in lookupKeys) {
                val raw = try {
                    dbLookup(k)
                } catch (_: Throwable) {
                    null
                }
                if (!raw.isNullOrBlank()) {
                    val cleaned = cleanEhTranslation(raw)
                    if (cleaned.isNotBlank()) return cleaned
                }
            }
        }

        // 2. Fallback to built-in EHWiki Chinese dictionary
        return when (cleanType) {
            "language" -> LANGUAGE_ZH[cleanName]
            "category" -> CATEGORY_ZH[cleanName]
            "parody" -> PARODY_ZH[cleanName] ?: TAG_ZH[cleanName]
            else -> TAG_ZH[cleanName] ?: LANGUAGE_ZH[cleanName] ?: CATEGORY_ZH[cleanName] ?: PARODY_ZH[cleanName]
        }
    }

    /**
     * Formats a compact bilingual chip label:
     * - With translation: `"巨乳 · big breasts (255k)"` (or without count if count <= 0)
     * - Without translation (e.g. artist/character name): `"name (count)"`
     */
    @JvmStatic
    fun formatChipLabel(tag: NhentaiTag, zhTranslation: String?): String {
        val countSuffix = formatCompactCount(tag.count)?.let { " ($it)" } ?: ""
        return if (!zhTranslation.isNullOrBlank() && !zhTranslation.equals(tag.name, ignoreCase = true)) {
            "$zhTranslation · ${tag.name}$countSuffix"
        } else {
            "${tag.name}$countSuffix"
        }
    }

    @JvmStatic
    fun formatCompactCount(count: Int): String? {
        if (count <= 0) return null
        return when {
            count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
            count >= 10_000 -> String.format(Locale.US, "%dk", count / 1_000)
            count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000.0)
            else -> count.toString()
        }
    }

    internal fun buildEhLookupKeys(cleanType: String, cleanName: String): List<String> {
        return when (cleanType) {
            "parody" -> listOf("p:$cleanName")
            "character" -> listOf("c:$cleanName")
            "artist" -> listOf("a:$cleanName")
            "group" -> listOf("g:$cleanName")
            "language" -> listOf("l:$cleanName")
            "category" -> listOf("r:$cleanName", "o:$cleanName")
            "tag" -> listOf("f:$cleanName", "m:$cleanName", "x:$cleanName", "o:$cleanName", cleanName)
            else -> listOf("$cleanType:$cleanName", "f:$cleanName", "m:$cleanName", "x:$cleanName", "o:$cleanName", cleanName)
        }
    }

    private fun cleanEhTranslation(raw: String): String {
        // EhTagTranslation occasionally wraps icon markdown like `![icon](...)中文` — strip any image syntax cleanly
        return raw.replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "").trim()
    }

    private fun safeGetDb(context: Context): EhTagDatabase? {
        return try {
            EhTagDatabase.getInstance(context)
        } catch (_: Throwable) {
            null
        }
    }

    private val NAMESPACE_ZH = mapOf(
        "parody" to "原作",
        "character" to "角色",
        "tag" to "标签",
        "artist" to "画师",
        "group" to "社团",
        "language" to "语言",
        "category" to "分类",
        "female" to "女性",
        "male" to "男性",
        "mixed" to "混合",
        "other" to "其他"
    )

    private val LANGUAGE_ZH = mapOf(
        "chinese" to "中文",
        "english" to "英文",
        "japanese" to "日文",
        "korean" to "韩文",
        "translated" to "翻译",
        "rewrite" to "改图",
        "speechless" to "无字",
        "text cleaned" to "去字"
    )

    private val CATEGORY_ZH = mapOf(
        "doujinshi" to "同人志",
        "manga" to "漫画",
        "artistcg" to "画师CG",
        "gamecg" to "游戏CG",
        "imageset" to "图集",
        "cosplay" to "Cosplay",
        "western" to "西方",
        "non-h" to "非H",
        "asianporn" to "亚洲色情",
        "misc" to "杂项"
    )

    private val PARODY_ZH = mapOf(
        "original" to "原创",
        "touhou project" to "东方Project",
        "fate grand order" to "命运-冠位指定",
        "fate stay night" to "命运之夜",
        "genshin impact" to "原神",
        "blue archive" to "蔚蓝档案",
        "azur lane" to "碧蓝航线",
        "honkai star rail" to "崩坏：星穹铁道",
        "honkai impact 3rd" to "崩坏3",
        "zenless zone zero" to "绝区零",
        "arknights" to "明日方舟",
        "kantai collection" to "舰队Collection",
        "granblue fantasy" to "碧蓝幻想",
        "the idolmaster" to "偶像大师",
        "idolmaster" to "偶像大师",
        "idolmaster cinderella girls" to "偶像大师 灰姑娘女孩",
        "idolmaster shiny colors" to "偶像大师 闪耀色彩",
        "pokemon" to "宝可梦",
        "naruto" to "火影忍者",
        "one piece" to "海贼王",
        "bleach" to "死神",
        "dragon ball" to "龙珠",
        "dragon ball z" to "龙珠Z",
        "neon genesis evangelion" to "新世纪福音战士",
        "sword art online" to "刀剑神域",
        "re zero" to "Re:从零开始的异世界生活",
        "re:zero kara hajimeru isekai seikatsu" to "Re:从零开始的异世界生活",
        "hololive" to "Hololive",
        "goddess of victory nikke" to "胜利女神：妮姬",
        "nikke" to "胜利女神：妮姬",
        "princess connect" to "公主连结",
        "umamusume" to "赛马娘",
        "uma musume pretty derby" to "赛马娘",
        "girls frontline" to "少女前线",
        "league of legends" to "英雄联盟",
        "final fantasy vii" to "最终幻想VII",
        "final fantasy" to "最终幻想",
        "persona 5" to "女神异闻录5",
        "nier automata" to "尼尔：机械纪元",
        "spy x family" to "间谍过家家",
        "chainsaw man" to "电锯人",
        "jujutsu kaisen" to "咒术回战",
        "demon slayer" to "鬼灭之刃",
        "kimetsu no yaiba" to "鬼灭之刃",
        "my hero academia" to "我的英雄学院",
        "boku no hero academia" to "我的英雄学院",
        "love live" to "Love Live!",
        "bang dream" to "BanG Dream!",
        "bocchi the rock" to "孤独摇滚",
        "sousou no frieren" to "葬送的芙莉莲",
        "frieren" to "葬送的芙莉莲",
        "oshi no ko" to "我推的孩子",
        "dandadan" to "胆大党",
        "street fighter" to "街头霸王",
        "overwatch" to "守望先锋",
        "resident evil" to "生化危机",
        "zelda" to "塞尔达传说",
        "the legend of zelda" to "塞尔达传说",
        "vocaloid" to "Vocaloid",
        "nijisanji" to "彩虹社",
        "mushoku tensei" to "无职转生",
        "konosuba" to "为美好的世界献上祝福",
        "kono subarashii sekai ni syukufuku o" to "为美好的世界献上祝福",
        "date a live" to "约会大作战",
        "to love-ru" to "出包王女",
        "highschool dxd" to "恶魔高校D×D",
        "kaguya-sama wa kokurasetai" to "辉夜大小姐想让我告白",
        "gotoubun no hanayome" to "五等分的新娘",
        "kanojo okarishimasu" to "租借女友",
        "sono bisque doll wa koi o suru" to "更衣人偶坠入爱河",
        "lycoris recoil" to "莉可丽丝",
        "cyberpunk edgerunners" to "赛博朋克：边缘行者",
        "wuthering waves" to "鸣潮",
        "monster hunter" to "怪物猎人",
        "fire emblem" to "火焰纹章",
        "xenoblade chronicles 2" to "异度神剑2",
        "splatoon" to "斯普拉遁",
        "mario" to "马里奥",
        "detective conan" to "名侦探柯南",
        "gintama" to "银魂",
        "attack on titan" to "进击的巨人",
        "shingeki no kyojin" to "进击的巨人",
        "hunter x hunter" to "全职猎人",
        "jojos bizarre adventure" to "JOJO的奇妙冒险",
        "gundam" to "机动战士高达",
        "code geass" to "反叛的鲁路修",
        "steins gate" to "命运石之门",
        "madoka magica" to "魔法少女小圆",
        "mahou shoujo madoka magica" to "魔法少女小圆"
    )

    // EHWiki / EhTagTranslation Chinese reference dictionary for top nhentai tags
    private val TAG_ZH = mapOf(
        // Format / Meta / Edition
        "full color" to "全彩",
        "full censorship" to "全程修正",
        "mosaic censorship" to "马赛克修正",
        "uncensored" to "无修正",
        "decensored" to "去码",
        "tankoubon" to "单行本",
        "anthology" to "合集",
        "multi-work series" to "系列合集",
        "story arc" to "剧情向",
        "webtoon" to "条漫",
        "digital" to "数字版",
        "3d" to "3D",
        "cg" to "CG",
        "ai generated" to "AI生成",
        "non-nude" to "无裸露",
        "nudity only" to "仅裸露",
        "no penetration" to "无插入",
        "incomplete" to "未完结",
        "sample" to "试阅",
        "variant set" to "差分集",
        "rough translation" to "机翻/粗翻",
        "extraneous ads" to "含广告页",
        "watermarked" to "带水印",
        "missing cover" to "缺封面",
        "out of order" to "页序混乱",
        "replaced" to "已替换",

        // Core Cast / Pairing
        "sole female" to "单女主",
        "sole male" to "单男主",
        "females only" to "仅女性",
        "males only" to "仅男性",
        "yuri" to "百合",
        "yaoi" to "耽美",
        "vanilla" to "纯爱",
        "wholesome" to "温馨治愈",
        "harem" to "后宫",
        "group" to "群交",
        "threesome" to "3P",
        "ffm threesome" to "两女一男",
        "mmf threesome" to "两男一女",
        "fft threesome" to "两女一扶她",
        "foursome" to "4P",
        "orgy" to "大乱交",
        "incest" to "乱伦",
        "sister" to "姐妹",
        "brother" to "兄弟",
        "mother" to "母亲",
        "daughter" to "女儿",
        "father" to "父亲",
        "aunt" to "阿姨/姑妈",
        "uncle" to "叔叔",
        "cousin" to "表亲",
        "twins" to "双胞胎",
        "childhood friend" to "青梅竹马",
        "housewife" to "人妻",
        "widow" to "寡妇",
        "bride" to "新娘",
        "teacher" to "教师",
        "tutor" to "家庭教师",
        "student" to "学生",
        "classmate" to "同学",
        "office lady" to "OL/职场女性",
        "boss" to "上司",
        "secretary" to "秘书",
        "maid" to "女仆",
        "nurse" to "护士",
        "doctor" to "医生",
        "policewoman" to "女警",
        "waitress" to "女服务员",
        "idol" to "偶像",
        "miko" to "巫女",
        "nun" to "修女",
        "princess" to "公主",
        "queen" to "女王",
        "witch" to "魔女",
        "magical girl" to "魔法少女",
        "kunoichi" to "女忍者",
        "knight" to "骑士",
        "soldier" to "士兵",
        "gyaru" to "辣妹",
        "ojousama" to "大小姐",
        "tomboy" to "假小子",
        "tsundere" to "傲娇",
        "yandere" to "病娇",
        "kuudere" to "三无/冰山",
        "dandere" to "内向娇",
        "milf" to "熟女",
        "dilf" to "大叔",
        "old man" to "老头",
        "ugly bastard" to "丑男",
        "bbm" to "胖男",
        "loli" to "萝莉",
        "shota" to "正太",
        "crossdressing" to "伪娘",
        "tomgirl" to "女装少年",
        "futanari" to "扶她",
        "dickgirl" to "扶她",
        "shemale" to "人妖",
        "femdom" to "女攻",
        "mesugaki" to "雌小鬼",
        "smalldom" to "小只攻",

        // Body & Appearance
        "big breasts" to "巨乳",
        "huge breasts" to "爆乳",
        "gigantic breasts" to "超乳",
        "medium breasts" to "美乳",
        "small breasts" to "贫乳",
        "flat chest" to "平胸",
        "big ass" to "巨尻",
        "huge ass" to "爆尻",
        "big areolae" to "大乳晕",
        "big nipples" to "大乳头",
        "inverted nipples" to "凹陷乳头",
        "puffy nipples" to "凸乳晕",
        "big penis" to "巨根",
        "huge penis" to "超巨根",
        "small penis" to "短小",
        "dark skin" to "黑皮/小麦色",
        "tanlines" to "晒痕",
        "gyaru-oh" to "黑皮辣男",
        "glasses" to "眼镜",
        "sunglasses" to "墨镜",
        "twintails" to "双马尾",
        "ponytail" to "马尾",
        "short hair" to "短发",
        "long hair" to "长发",
        "very long hair" to "超长发",
        "bob cut" to "波波头",
        "braid" to "麻花辫",
        "bun" to "丸子头",
        "ahoge" to "呆毛",
        "hair over one eye" to "遮单眼",
        "bald" to "光头",
        "blonde hair" to "金发",
        "silver hair" to "银发",
        "white hair" to "白发",
        "black hair" to "黑发",
        "pink hair" to "粉发",
        "red hair" to "红发",
        "blue hair" to "蓝发",
        "green hair" to "绿发",
        "purple hair" to "紫发",
        "brown hair" to "棕发",
        "freckles" to "雀斑",
        "mole" to "美人痣",
        "thick eyebrows" to "粗眉",
        "heterochromia" to "异色瞳",
        "heart pupil" to "爱心眼",
        "unusual pupils" to "特殊瞳孔",
        "fangs" to "虎牙",
        "pointy ears" to "尖耳",
        "elf" to "精灵",
        "dark elf" to "黑暗精灵",
        "catgirl" to "猫娘",
        "fox girl" to "狐娘",
        "wolf girl" to "狼娘",
        "bunny girl" to "兔女郎",
        "cowgirl" to "奶牛娘",
        "dog girl" to "犬娘",
        "horse girl" to "马娘",
        "dragon girl" to "龙娘",
        "demon girl" to "恶魔娘/魅魔",
        "succubus" to "魅魔",
        "angel" to "天使",
        "vampire" to "吸血鬼",
        "ghost" to "幽灵",
        "oni" to "鬼娘",
        "monster girl" to "魔物娘",
        "monster" to "魔物",
        "orc" to "兽人",
        "goblin" to "哥布林",
        "slime" to "史莱姆",
        "robot" to "机器人",
        "alien" to "外星人",
        "furry" to "福瑞/兽人",
        "kemonomimi" to "兽耳娘",
        "animal ears" to "兽耳",
        "tail" to "尾巴",
        "horns" to "角",
        "wings" to "翅膀",
        "halo" to "光环",
        "tall girl" to "高个女生",
        "tall man" to "高大男性",
        "petite" to "娇小",
        "chubby" to "微胖/肉感",
        "bbw" to "丰满",
        "muscle" to "肌肉",
        "muscular" to "肌肉",
        "giantess" to "巨大娘",
        "mini girl" to "迷你娘",
        "pregnant" to "怀孕",
        "lactation" to "母乳/泌乳",
        "pubic hair" to "阴毛",
        "hairy" to "多毛",
        "hairy armpits" to "腋毛",
        "shaved" to "剃毛/白虎",
        "piercing" to "穿环",
        "tattoo" to "纹身",
        "womb tattoo" to "淫纹",
        "scar" to "伤疤",
        "bandages" to "绷带",
        "eyepatch" to "眼罩",
        "sweating" to "流汗",
        "tears" to "泪目",
        "blushing" to "脸红",
        "ahegao" to "阿黑颜",
        "drooling" to "流口水",
        "tongue out" to "吐舌",

        // Clothing & Accessories
        "schoolgirl uniform" to "女学生制服",
        "schoolboy uniform" to "男学生制服",
        "sailor uniform" to "水手服",
        "blazer" to "西式校服",
        "gymshorts" to "体操短裤",
        "bloomers" to "布鲁马/体操服",
        "tracksuit" to "运动服",
        "school swimsuit" to "死库水/校园泳装",
        "swimsuit" to "泳装",
        "bikini" to "比基尼",
        "micro bikini" to "超小比基尼",
        "sling bikini" to "V字泳装",
        "stockings" to "长筒袜",
        "thighhighs" to "过膝袜",
        "kneesocks" to "中筒袜",
        "socks" to "袜子",
        "pantyhose" to "连裤袜/丝袜",
        "fishnets" to "渔网袜",
        "garters" to "吊带袜",
        "garter belt" to "吊袜带",
        "lingerie" to "情趣内衣",
        "panties" to "内裤",
        "bra" to "胸罩",
        "bodysuit" to "紧身衣",
        "latex" to "乳胶衣",
        "leotard" to "连体衣",
        "catsuit" to "猫女紧身衣",
        "kimono" to "和服",
        "yukata" to "浴衣",
        "china dress" to "旗袍",
        "gothic lolita" to "哥特萝莉",
        "apron" to "围裙",
        "naked apron" to "裸体围裙",
        "naked shirt" to "裸体衬衫",
        "naked ribbon" to "裸体丝带",
        "cheerleader" to "啦啦队",
        "wedding dress" to "婚纱",
        "business suit" to "西装",
        "lab coat" to "白大褂",
        "military" to "军装",
        "cosplaying" to "Cosplay",
        "collar" to "项圈",
        "choker" to "颈环",
        "leash" to "牵引绳",
        "ribbon" to "丝带",
        "gloves" to "手套",
        "high heels" to "高跟鞋",
        "boots" to "靴子",
        "barefoot" to "赤脚",
        "blindfold" to "眼罩",
        "gag" to "口球",
        "handcuffs" to "手铐",
        "pasties" to "乳贴",
        "mask" to "面具",

        // Acts, Themes & Story Elements
        "nakadashi" to "中出",
        "creampie" to "中出",
        "defloration" to "破处",
        "virginity" to "处男/初夜",
        "impregnation" to "受孕",
        "unprotected sex" to "无套",
        "condom" to "避孕套",
        "blowjob" to "口交",
        "deepthroat" to "深喉",
        "paizuri" to "乳交",
        "handjob" to "手交",
        "footjob" to "足交",
        "thighjob" to "腿交",
        "armpit sex" to "腋交",
        "hairjob" to "发交",
        "cunnilingus" to "舔阴",
        "rimjob" to "舔肛",
        "anilingus" to "舔肛",
        "anal" to "肛交",
        "double penetration" to "双重插入",
        "triple penetration" to "三重插入",
        "fingering" to "指交",
        "fisting" to "拳交",
        "tribadism" to "磨豆腐",
        "scissoring" to "剪刀脚",
        "frottage" to "素股",
        "sumata" to "素股",
        "hotdogging" to "臀交",
        "facial" to "颜射",
        "bukkake" to "精液浴",
        "swallowing" to "吞精",
        "cum in mouth" to "口爆",
        "cumflation" to "精液灌满",
        "stomach deformation" to "顶到胃/腹凸",
        "x-ray" to "透视",
        "internal view" to "体内透视",
        "cross-section" to "断面图",
        "kissing" to "接吻",
        "french kiss" to "舌吻",
        "hugging" to "拥抱",
        "cuddling" to "依偎",
        "hand holding" to "十指相扣",
        "masturbation" to "自慰",
        "mutual masturbation" to "互相自慰",
        "squirting" to "潮吹",
        "urination" to "排尿",
        "watersports" to "圣水",
        "bondage" to "捆绑",
        "shibari" to "龟甲缚",
        "bdsm" to "BDSM",
        "spanking" to "打屁股",
        "whip" to "鞭打",
        "tickling" to "挠痒痒",
        "foot licking" to "舔足",
        "worship" to "崇拜",
        "femdom" to "女攻",
        "domination loss" to "反客为主",
        "humiliation" to "羞辱",
        "exhibitionism" to "露出",
        "voyeurism" to "偷窥",
        "peeping" to "偷窥",
        "filming" to "拍摄/录像",
        "public use" to "公共肉便器",
        "outdoor" to "户外",
        "hot spring" to "温泉",
        "onsen" to "温泉",
        "bathroom" to "浴室",
        "beach" to "海滩",
        "pool" to "泳池",
        "classroom" to "教室",
        "train" to "电车",
        "chikan" to "电车痴汉",
        "love hotel" to "情趣旅馆",
        "netorare" to "NTR/牛头人",
        "ntr" to "NTR/牛头人",
        "cheating" to "出轨",
        "cuckold" to "绿帽",
        "swinging" to "换妻",
        "blackmail" to "胁迫/勒索",
        "rape" to "强奸",
        "sleeping" to "睡奸",
        "unconscious" to "昏迷",
        "time stop" to "时间停止",
        "drugs" to "下药",
        "aphrodisiac" to "催情药",
        "drunk" to "醉酒",
        "mind control" to "精神控制/催眠",
        "hypnosis" to "催眠",
        "mind break" to "精神崩溃",
        "moral degeneration" to "常识改变",
        "corruption" to "堕落",
        "brainwashing" to "洗脑",
        "possession" to "附身",
        "body swap" to "身体交换",
        "gender bender" to "性转换",
        "transformation" to "变身",
        "age progression" to "成长化",
        "age regression" to "幼化",
        "prostitution" to "援交/卖春",
        "enjo kosai" to "援助交际",
        "compensated dating" to "援交",
        "sugar daddy" to "包养",
        "sex toys" to "情趣玩具",
        "vibrator" to "震动棒",
        "dildo" to "假阳具",
        "anal beads" to "肛珠",
        "buttplug" to "肛塞",
        "machine" to "机械奸",
        "tentacles" to "触手",
        "parasite" to "寄生",
        "eggs" to "产卵",
        "oviposition" to "产卵",
        "inflation" to "膨腹",
        "breast expansion" to "丰胸",
        "nipple fuck" to "乳头插入",
        "urethra insertion" to "尿道插入",
        "cervix penetration" to "子宫口插入",
        "guro" to "猎奇/血腥",
        "scat" to "排泄物",
        "vore" to "吞食",
        "ryona" to "虐待",
        "snuff" to "猎杀",
        "bestiality" to "兽交",
        "insect" to "虫奸",
        "first person perspective" to "第一人称视角",
        "pov" to "第一视角",
        "mating press" to "种付压制",
        "missionary" to "正常位",
        "doggy style" to "后入",
        "cowgirl position" to "骑乘位",
        "reverse cowgirl" to "背面骑乘",
        "standing sex" to "站立位",
        "amazon position" to "女上位",
        "69" to "69式",
        "facesitting" to "颜面骑乘",
        "piledriver" to "打桩机位",
        "full nelson" to "火车便当",
        "suspended congress" to "悬空体位",
        "focus anal" to "专注肛交",
        "focus blowjob" to "专注口交",
        "focus paizuri" to "专注乳交",
        "focus footjob" to "专注足交",
        "comedy" to "喜剧",
        "romance" to "恋爱",
        "drama" to "剧情",
        "horror" to "恐怖",
        "action" to "动作",
        "fantasy" to "奇幻",
        "sci-fi" to "科幻",
        "slice of life" to "日常",
        "historical" to "历史",
        "school" to "校园",
        "sports" to "运动",
        "sole dickgirl" to "单扶她",
        "hidden sex" to "隐秘性爱",
        "table masturbation" to "桌角自慰",
        "underwater" to "水下",
        "wet clothes" to "湿身",
        "torn clothes" to "爆衣",
        "clothed sex" to "着衣性爱",
        "clothed female nude male" to "女着衣男裸",
        "clothed male nude female" to "男着衣女裸",
        "lingerie" to "情趣内衣",
        "pantyshot" to "走光",
        "upskirt" to "裙底风光",
        "breast feeding" to "哺乳",
        "milking" to "挤奶",
        "oil" to "精油",
        "lotion" to "润滑液",
        "massage" to "按摩",
        "bikini armor" to "比基尼铠甲",
        "elf ears" to "精灵耳",
        "oni girl" to "鬼娘",
        "virgin" to "处女"
    )
}
