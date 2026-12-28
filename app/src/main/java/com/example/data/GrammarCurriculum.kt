package com.example.data

enum class JlptLevel(val label: String, val subtitle: String) {
    N5("N5", "基礎助詞與句型"),
    N4("N4", "動詞活用與接續"),
    N3("N3", "條件句與進階表現"),
    N2("N2", "書面語氣與複合句型"),
    N1("N1", "高階新聞與精微語感");

    companion object {
        fun fromRaw(raw: String?): JlptLevel =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: N3
    }
}

enum class QuestionType(val label: String) {
    GRAMMAR("語法"),
    VOCAB("詞彙");

    companion object {
        fun fromRaw(raw: String?): QuestionType =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: GRAMMAR
    }
}

enum class CurriculumPackOrigin(val label: String) {
    BUILTIN("逐關解鎖"),
    PUBLIC_CLOUD("公開題庫"),
    PERSONAL_CLOUD("私人同步"),
    LOCAL_IMPORT("本機匯入");

    companion object {
        fun fromRaw(raw: String?): CurriculumPackOrigin =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: PUBLIC_CLOUD
    }
}

data class GrammarOption(
    val id: String,
    val text: String,
    val reading: String
)

data class GrammarStage(
    val id: String,
    val stageNumber: Int,
    val jlptLevel: JlptLevel,
    val category: String,
    val grammarPoint: String,
    val sentenceBefore: String,
    val sentenceAfter: String,
    val furiganaHint: String,
    val translationZh: String,
    val options: List<GrammarOption>,
    val correctOptionIndex: Int,
    val explanationZh: String,
    val questionType: QuestionType = QuestionType.GRAMMAR,
    val packId: String = GrammarCurriculum.BUILTIN_PACK_ID,
    val sourceTitle: String = "",
    val sourceUrl: String = ""
) {
    val isBuiltinCore: Boolean
        get() = packId == GrammarCurriculum.BUILTIN_PACK_ID
}

data class CurriculumPack(
    val packId: String,
    val title: String,
    val version: Int = 1,
    val sourceName: String = "",
    val jlptLevels: List<JlptLevel> = emptyList(),
    val questionCount: Int = 0,
    val publishedAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
    val isBuiltin: Boolean = false,
    val origin: CurriculumPackOrigin = if (isBuiltin) {
        CurriculumPackOrigin.BUILTIN
    } else {
        CurriculumPackOrigin.PUBLIC_CLOUD
    }
) {
    val isDeletable: Boolean
        get() = origin == CurriculumPackOrigin.LOCAL_IMPORT ||
            origin == CurriculumPackOrigin.PERSONAL_CLOUD
}

data class BadgeDefinition(
    val id: String,
    val title: String,
    val description: String,
    val iconKey: String,
    val targetLabel: String
)

object GrammarCurriculum {

    const val BUILTIN_PACK_ID = "builtin_core"
    const val BUILTIN_PACK_TITLE = "內建基礎關卡"

    val stages: List<GrammarStage> = listOf(
        // ==================== N5 (Stages 1 - 5) ====================
        GrammarStage(
            id = "stage_01",
            stageNumber = 1,
            jlptLevel = JlptLevel.N5,
            category = "場所助詞",
            grammarPoint = "動作場所「で」",
            sentenceBefore = "毎日、図書館",
            sentenceAfter = "日本語を勉強します。",
            furiganaHint = "まいにち、としょかん（　）にほんごを べんきょうします。",
            translationZh = "我每天都在圖書館學習日語。",
            options = listOf(
                GrammarOption("a", "に", "ni"),
                GrammarOption("b", "で", "de"),
                GrammarOption("c", "へ", "e"),
                GrammarOption("d", "を", "o")
            ),
            correctOptionIndex = 1,
            explanationZh = "「で」用來標示動作發生的場所（在圖書館「學習」）。「に」多用於表示存在位置或移動目的地。"
        ),
        GrammarStage(
            id = "stage_02",
            stageNumber = 2,
            jlptLevel = JlptLevel.N5,
            category = "時間助詞",
            grammarPoint = "具體時間「に」",
            sentenceBefore = "毎朝七時",
            sentenceAfter = "起きて、コーヒーを飲みます。",
            furiganaHint = "まいあさ しちじ（　）おきて、コーヒーを のみます。",
            translationZh = "我每天早上七點起床，然後喝咖啡。",
            options = listOf(
                GrammarOption("a", "で", "de"),
                GrammarOption("b", "が", "ga"),
                GrammarOption("c", "に", "ni"),
                GrammarOption("d", "を", "o")
            ),
            correctOptionIndex = 2,
            explanationZh = "帶有具體數字的時間點（如七時、月曜日）後方要接助詞「に」，表示動作發生的確切時刻。"
        ),
        GrammarStage(
            id = "stage_03",
            stageNumber = 3,
            jlptLevel = JlptLevel.N5,
            category = "起點與終點",
            grammarPoint = "起點「から」",
            sentenceBefore = "家",
            sentenceAfter = "駅まで歩いて十分かかります。",
            furiganaHint = "いえ（　）えきまで あるいて じゅっぷん かかります。",
            translationZh = "從家裡走到車站需要花十分鐘。",
            options = listOf(
                GrammarOption("a", "から", "kara"),
                GrammarOption("b", "まで", "made"),
                GrammarOption("c", "より", "yori"),
                GrammarOption("d", "ほど", "hodo")
            ),
            correctOptionIndex = 0,
            explanationZh = "「AからBまで」表示空間或時間的「從 A 到 B」。句尾已有「駅まで」，因此前面填入起點「から」。"
        ),
        GrammarStage(
            id = "stage_04",
            stageNumber = 4,
            jlptLevel = JlptLevel.N5,
            category = "喜好對象",
            grammarPoint = "對象助詞「が」",
            sentenceBefore = "私は日本の古い映画",
            sentenceAfter = "大好きです。",
            furiganaHint = "わたしは にほんの ふるい えいが（　）だいすきです。",
            translationZh = "我非常喜歡日本的老電影。",
            options = listOf(
                GrammarOption("a", "を", "o"),
                GrammarOption("b", "に", "ni"),
                GrammarOption("c", "で", "de"),
                GrammarOption("d", "が", "ga")
            ),
            correctOptionIndex = 3,
            explanationZh = "「好き・嫌い・上手・下手」等表示好惡或能力的形容動詞，其對象必須使用助詞「が」而非「を」。"
        ),
        GrammarStage(
            id = "stage_05",
            stageNumber = 5,
            jlptLevel = JlptLevel.N5,
            category = "存在句型",
            grammarPoint = "移動手段「で」",
            sentenceBefore = "週末は新幹線",
            sentenceAfter = "京都へ行きました。",
            furiganaHint = "しゅうまつは しんかんせん（　）きょうとへ いきました。",
            translationZh = "週末我搭新幹線去了京都。",
            options = listOf(
                GrammarOption("a", "と", "to"),
                GrammarOption("b", "で", "de"),
                GrammarOption("c", "に", "ni"),
                GrammarOption("d", "が", "ga")
            ),
            correctOptionIndex = 1,
            explanationZh = "交通工具、工具或方法後面加上「で」，表示「搭乘／使用某種手段」。"
        ),

        // ==================== N4 (Stages 6 - 10) ====================
        GrammarStage(
            id = "stage_06",
            stageNumber = 6,
            jlptLevel = JlptLevel.N4,
            category = "經驗表現",
            grammarPoint = "經驗「〜たことがある」",
            sentenceBefore = "北海道へ行った",
            sentenceAfter = "ありますか。",
            furiganaHint = "ほっかいどうへ いった（　）ありますか。",
            translationZh = "你曾經去過北海道嗎？",
            options = listOf(
                GrammarOption("a", "ものが", "mono ga"),
                GrammarOption("b", "ことが", "koto ga"),
                GrammarOption("c", "ときに", "toki ni"),
                GrammarOption("d", "ように", "you ni")
            ),
            correctOptionIndex = 1,
            explanationZh = "「動詞た形＋ことがある」用來表達過去曾經有過的經驗，疑問句為「〜たことがありますか」。"
        ),
        GrammarStage(
            id = "stage_07",
            stageNumber = 7,
            jlptLevel = JlptLevel.N4,
            category = "順接與逆接",
            grammarPoint = "逆接「〜のに」",
            sentenceBefore = "たくさん練習した",
            sentenceAfter = "、試合に負けてしまいました。",
            furiganaHint = "たくさん れんしゅうした（　）、しあいに まけてしまいました。",
            translationZh = "明明練習了這麼多，比賽還是輸掉了。",
            options = listOf(
                GrammarOption("a", "ので", "node"),
                GrammarOption("b", "から", "kara"),
                GrammarOption("c", "のに", "noni"),
                GrammarOption("d", "ため", "tame")
            ),
            correctOptionIndex = 2,
            explanationZh = "「のに」表示「明明……卻……」，帶有說話者感到意外、遺憾或不滿的語氣。「ので／から」則用於因果順接。"
        ),
        GrammarStage(
            id = "stage_08",
            stageNumber = 8,
            jlptLevel = JlptLevel.N4,
            category = "動作列舉",
            grammarPoint = "列舉「〜たり〜たりする」",
            sentenceBefore = "休みの日は本を読んだり、音楽を",
            sentenceAfter = "します。",
            furiganaHint = "やすみのひは ほんを よんだり、おんがくを（　）します。",
            translationZh = "放假的時候我會看看書、聽聽音樂等等。",
            options = listOf(
                GrammarOption("a", "聞いて", "kiite"),
                GrammarOption("b", "聞くなら", "kiku nara"),
                GrammarOption("c", "聞いたり", "kiitari"),
                GrammarOption("d", "聞いても", "kiitemo")
            ),
            correctOptionIndex = 2,
            explanationZh = "「〜たり〜たりする」用於舉出代表性的數個動作，前後動詞都需改成「た形＋り」，最後接「する」。"
        ),
        GrammarStage(
            id = "stage_09",
            stageNumber = 9,
            jlptLevel = JlptLevel.N4,
            category = "事前準備",
            grammarPoint = "事先「〜ておく」",
            sentenceBefore = "旅行の前に、ホテルを予約",
            sentenceAfter = "おきましょう。",
            furiganaHint = "りょこうの まえに、ホテルを よやく（　）おきましょう。",
            translationZh = "在旅行之前，我們先把飯店訂好吧。",
            options = listOf(
                GrammarOption("a", "して", "shite"),
                GrammarOption("b", "した", "shita"),
                GrammarOption("c", "する", "suru"),
                GrammarOption("d", "しよう", "shiyou")
            ),
            correctOptionIndex = 0,
            explanationZh = "「動詞て形＋おく」表示為了某個目的事先做好準備。動詞「予約する」的て形為「予約して」。"
        ),
        GrammarStage(
            id = "stage_10",
            stageNumber = 10,
            jlptLevel = JlptLevel.N4,
            category = "能力變化",
            grammarPoint = "變化「〜ようになる」",
            sentenceBefore = "毎日聞いていたら、少しずつ日本語が",
            sentenceAfter = "なりました。",
            furiganaHint = "まいにち きいていたら、すこしずつ にほんごが（　）なりました。",
            translationZh = "每天持續聽下來，漸漸地變得聽得懂日語了。",
            options = listOf(
                GrammarOption("a", "わかって", "wakatte"),
                GrammarOption("b", "わかるように", "wakaru you ni"),
                GrammarOption("c", "わかったそうに", "wakatta sou ni"),
                GrammarOption("d", "わかりながら", "wakarinagara")
            ),
            correctOptionIndex = 1,
            explanationZh = "「動詞原形／可能形＋ようになる」表示能力或習慣從原本不會／沒有，逐漸轉變為會／有的狀態。"
        ),

        // ==================== N3 (Stages 11 - 15) ====================
        GrammarStage(
            id = "stage_11",
            stageNumber = 11,
            jlptLevel = JlptLevel.N3,
            category = "因果歸結",
            grammarPoint = "正面原因「〜おかげで」",
            sentenceBefore = "先生の丁寧な指導の",
            sentenceAfter = "、試験に合格できました。",
            furiganaHint = "せんせいの ていねいな しどうの（　）、しけんに ごうかくできました。",
            translationZh = "多虧了老師細心的指導，我才順利通過了考試。",
            options = listOf(
                GrammarOption("a", "せいで", "sei de"),
                GrammarOption("b", "おかげで", "okage de"),
                GrammarOption("c", "わりに", "wari ni"),
                GrammarOption("d", "くせに", "kuse ni")
            ),
            correctOptionIndex = 1,
            explanationZh = "「〜おかげで」用於表達帶來正面好結果的原因（多虧了……）。相對地，「〜せいで」則用於負面結果。"
        ),
        GrammarStage(
            id = "stage_12",
            stageNumber = 12,
            jlptLevel = JlptLevel.N3,
            category = "同時進行",
            grammarPoint = "趁著「〜うちに」",
            sentenceBefore = "熱いうちに食べないと、冷めてしまいますよ。温かいうち",
            sentenceAfter = "どうぞ。",
            furiganaHint = "あついうちに たべないと、さめてしまいますよ。あたたかいうち（　）どうぞ。",
            translationZh = "不趁熱吃的話會涼掉喔，請趁溫熱的時候享用。",
            options = listOf(
                GrammarOption("a", "を", "o"),
                GrammarOption("b", "で", "de"),
                GrammarOption("c", "に", "ni"),
                GrammarOption("d", "へ", "e")
            ),
            correctOptionIndex = 2,
            explanationZh = "「〜うちに」表示「趁著某種狀態還沒改變之前趕快做某事」。固定搭配助詞「に」。"
        ),
        GrammarStage(
            id = "stage_13",
            stageNumber = 13,
            jlptLevel = JlptLevel.N3,
            category = "比例遞進",
            grammarPoint = "越……越……「〜ば〜ほど」",
            sentenceBefore = "日本語は勉強すればする",
            sentenceAfter = "、面白くなります。",
            furiganaHint = "にほんごは べんきょうすれば する（　）、おもしろくなります。",
            translationZh = "日語越學越覺得有趣。",
            options = listOf(
                GrammarOption("a", "ほど", "hodo"),
                GrammarOption("b", "ばかり", "bakari"),
                GrammarOption("c", "どころか", "dokoroka"),
                GrammarOption("d", "ついでに", "tsuideni")
            ),
            correctOptionIndex = 0,
            explanationZh = "「〜ば〜ほど」表示隨著前項程度增加，後項程度也隨之遞增（越……越……）。"
        ),
        GrammarStage(
            id = "stage_14",
            stageNumber = 14,
            jlptLevel = JlptLevel.N3,
            category = "推論確信",
            grammarPoint = "理應如此「〜はずだ」",
            sentenceBefore = "鍵はさっき机の上に置いたから、そこにある",
            sentenceAfter = "です。",
            furiganaHint = "かぎは さっき つくえの うえに おいたから、そこに ある（　）です。",
            translationZh = "鑰匙剛才放在桌上了，應該就在那裡才對。",
            options = listOf(
                GrammarOption("a", "わけ", "wake"),
                GrammarOption("b", "とおり", "toori"),
                GrammarOption("c", "はず", "hazu"),
                GrammarOption("d", "まま", "mama")
            ),
            correctOptionIndex = 2,
            explanationZh = "「〜はずだ」表示根據客觀依據做出的高度確信推論（按理說應該……）。"
        ),
        GrammarStage(
            id = "stage_15",
            stageNumber = 15,
            jlptLevel = JlptLevel.N3,
            category = "順便動作",
            grammarPoint = "順便「〜ついでに」",
            sentenceBefore = "郵便局へ行く",
            sentenceAfter = "、この手紙を出してくれませんか。",
            furiganaHint = "ゆうびんきょくへ いく（　）、この てがみを だしてくれませんか。",
            translationZh = "你去郵局的時候，可以順便幫我寄這封信嗎？",
            options = listOf(
                GrammarOption("a", "かわりに", "kawari ni"),
                GrammarOption("b", "ついでに", "tsuide ni"),
                GrammarOption("c", "おかげで", "okage de"),
                GrammarOption("d", "せいで", "sei de")
            ),
            correctOptionIndex = 1,
            explanationZh = "「〜ついでに」表示在做主要動作的同時，利用這個機會順便做另一件事。"
        )
    )

    val badges: List<BadgeDefinition> = listOf(
        BadgeDefinition(
            id = "first_unlock",
            title = "初試啼聲",
            description = "成功透過轉盤解鎖第 1 道日語語法鎖。",
            iconKey = "key",
            targetLabel = "解鎖 1 關"
        ),
        BadgeDefinition(
            id = "streak_3",
            title = "手感覺醒",
            description = "連續 3 關都在第一次嘗試就精準開鎖。",
            iconKey = "bolt",
            targetLabel = "3 連擊"
        ),
        BadgeDefinition(
            id = "streak_5",
            title = "精密鎖匠",
            description = "達成 5 次連續一次解鎖的高精度紀錄。",
            iconKey = "stars",
            targetLabel = "5 連擊"
        ),
        BadgeDefinition(
            id = "n5_master",
            title = "N5 助詞通關",
            description = "完整解鎖全部 5 道 N5 基礎助詞與句型關卡。",
            iconKey = "verified",
            targetLabel = "N5 5/5"
        ),
        BadgeDefinition(
            id = "n4_master",
            title = "N4 活用大師",
            description = "完整解鎖全部 5 道 N4 動詞活用與接續關卡。",
            iconKey = "workspace",
            targetLabel = "N4 5/5"
        ),
        BadgeDefinition(
            id = "n3_master",
            title = "N3 語法宗師",
            description = "完整解鎖全部 5 道 N3 條件與進階表現關卡。",
            iconKey = "crown",
            targetLabel = "N3 5/5"
        ),
        BadgeDefinition(
            id = "perfect_5",
            title = "零失誤開鎖",
            description = "累計有 5 道關卡達成「一次開鎖」完美通關。",
            iconKey = "shield",
            targetLabel = "5 關完美"
        ),
        BadgeDefinition(
            id = "all_unlocked",
            title = "萬鎖皆開",
            description = "解鎖全部 15 道日語語法鎖，成為真正的文法鎖匠。",
            iconKey = "trophy",
            targetLabel = "15/15 完鎖"
        )
    )

    val builtinStageIds: Set<String> = stages.map { it.id }.toSet()

    val builtinPack: CurriculumPack = CurriculumPack(
        packId = BUILTIN_PACK_ID,
        title = BUILTIN_PACK_TITLE,
        version = 1,
        sourceName = "內建精選題庫",
        jlptLevels = listOf(JlptLevel.N5, JlptLevel.N4, JlptLevel.N3),
        questionCount = stages.size,
        isBuiltin = true,
        origin = CurriculumPackOrigin.BUILTIN
    )

    fun stageByNumber(number: Int): GrammarStage =
        stages.firstOrNull { it.stageNumber == number } ?: stages.first()

    fun evaluateUnlockedBadges(
        completedStageIds: Set<String>,
        bestStreak: Int,
        perfectStageCount: Int,
        totalClearedCount: Int = completedStageIds.size
    ): List<String> {
        val earned = linkedSetOf<String>()
        if (completedStageIds.isNotEmpty() || totalClearedCount > 0) earned.add("first_unlock")
        if (bestStreak >= 3) earned.add("streak_3")
        if (bestStreak >= 5) earned.add("streak_5")

        val n5Ids = stages.filter { it.jlptLevel == JlptLevel.N5 }.map { it.id }
        val n4Ids = stages.filter { it.jlptLevel == JlptLevel.N4 }.map { it.id }
        val n3Ids = stages.filter { it.jlptLevel == JlptLevel.N3 }.map { it.id }

        if (n5Ids.all { it in completedStageIds }) earned.add("n5_master")
        if (n4Ids.all { it in completedStageIds }) earned.add("n4_master")
        if (n3Ids.all { it in completedStageIds }) earned.add("n3_master")
        if (perfectStageCount >= 5) earned.add("perfect_5")
        if (stages.all { it.id in completedStageIds }) earned.add("all_unlocked")

        return earned.toList()
    }
}
