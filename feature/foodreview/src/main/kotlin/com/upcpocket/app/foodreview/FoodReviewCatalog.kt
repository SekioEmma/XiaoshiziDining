package com.upcpocket.app.foodreview

/**
 * 美食评价静态目录与多级/全文索引引擎。
 *
 * 覆盖两校区 5 座餐厅、14 个楼层、每层 15 个窗口（共 210 个窗口）。
 */
object FoodReviewCatalog {

    const val STALLS_PER_FLOOR = 15

    val canteens: List<FoodCanteen> = listOf(
        FoodCanteen(
            id = "tdw_hcy",
            campus = FoodCampus.TANGDAOWAN,
            name = "荟萃苑餐厅",
            shortCode = "HCY",
            floorCount = 3,
            aliases = listOf("荟萃苑", "荟萃", "hcy"),
        ),
        FoodCanteen(
            id = "tdw_yly",
            campus = FoodCampus.TANGDAOWAN,
            name = "玉兰苑餐厅",
            shortCode = "YLY",
            floorCount = 3,
            aliases = listOf("玉兰苑", "玉兰", "yly"),
        ),
        FoodCanteen(
            id = "tdw_tdw",
            campus = FoodCampus.TANGDAOWAN,
            name = "唐岛湾餐厅",
            shortCode = "TDW",
            floorCount = 2,
            aliases = listOf("唐岛湾餐厅", "唐岛湾", "tdw"),
        ),
        FoodCanteen(
            id = "gzk_lsw",
            campus = FoodCampus.GUZHENKOU,
            name = "灵山湾餐厅",
            shortCode = "LSW",
            floorCount = 3,
            aliases = listOf("灵山湾", "灵山", "lsw"),
        ),
        FoodCanteen(
            id = "gzk_zsw",
            campus = FoodCampus.GUZHENKOU,
            name = "珠山湾餐厅",
            shortCode = "ZSW",
            floorCount = 3,
            aliases = listOf("珠山湾", "珠山", "zsw"),
        ),
    )

    private val canteenMap: Map<String, FoodCanteen> = canteens.associateBy { it.id }

    val allStalls: List<FoodStall> = canteens.flatMap { canteen ->
        (1..canteen.floorCount).flatMap { floor ->
            (1..STALLS_PER_FLOOR).map { windowNumber ->
                val paddedWindow = windowNumber.toString().padStart(2, '0')
                FoodStall(
                    id = "${canteen.id}_f${floor}_w$paddedWindow",
                    campus = canteen.campus,
                    canteenId = canteen.id,
                    canteenName = canteen.name,
                    canteenShortCode = canteen.shortCode,
                    floor = floor,
                    windowNumber = windowNumber,
                    indexCode = "${canteen.shortCode}-$floor-$paddedWindow",
                )
            }
        }
    }

    private val stallMap: Map<String, FoodStall> = allStalls.associateBy { it.id }
    private val stallIndexMap: Map<String, Int> = allStalls.mapIndexed { idx, stall -> stall.id to idx }.toMap()

    fun canteensFor(campus: FoodCampus): List<FoodCanteen> =
        canteens.filter { it.campus == campus }

    fun canteenById(id: String): FoodCanteen? = canteenMap[id]

    fun stallsFor(canteenId: String, floor: Int): List<FoodStall> =
        allStalls.filter { it.canteenId == canteenId && it.floor == floor }

    fun stallById(id: String): FoodStall? = stallMap[id]

    /**
     * 在同一楼层（或相邻楼层）内按偏移量查找相邻窗口，用于详情页快捷切换。
     */
    fun adjacentStall(stallId: String, delta: Int): FoodStall? {
        val current = stallMap[stallId] ?: return null
        val sameFloor = stallsFor(current.canteenId, current.floor)
        val idx = sameFloor.indexOfFirst { it.id == stallId }
        if (idx < 0) return null
        return sameFloor.getOrNull(idx + delta)
    }

    /**
     * 多级与全文索引检索。
     *
     * 支持：
     * - 索引码检索：如 `HCY-2-08`、`lsw-3-15`、`hcy2-8`、`2-08`
     * - 自然语言连续短语（无需空格）：如 `灵山湾2层8号`、`荟萃苑1F`、`唐岛湾二楼15号窗口`
     * - 空格分隔组合词：如 `玉兰苑 3层`、`古镇口 12号`
     * - 评价正文、推荐菜品与标签全文检索
     */
    fun searchStalls(
        query: String,
        campusFilter: FoodCampus? = null,
        reviewsByStall: Map<String, List<FoodReview>> = emptyMap(),
    ): List<FoodStall> {
        val candidates = if (campusFilter == null) {
            allStalls
        } else {
            allStalls.filter { it.campus == campusFilter }
        }
        val normalized = query.trim().lowercase()
        if (normalized.isBlank()) return candidates

        val parsed = parseQuery(normalized)
        val scored = mutableListOf<Pair<Int, FoodStall>>()

        for (stall in candidates) {
            val canteen = canteenMap[stall.canteenId]
            val reviews = reviewsByStall[stall.id].orEmpty()
            val score = scoreStall(stall, canteen, reviews, parsed)
            if (score > 0) {
                scored += score to stall
            }
        }

        return scored
            .sortedWith(
                compareByDescending<Pair<Int, FoodStall>> { it.first }
                    .thenBy { stallIndexMap[it.second.id] ?: Int.MAX_VALUE },
            )
            .map { it.second }
    }

    private data class ParsedIndexQuery(
        val raw: String,
        val compactCode: String,
        val floorHint: Int?,
        val windowHint: Int?,
        val textTokens: List<String>,
    )

    private val floorRegex = Regex("""([1-3一二三])[层楼]|([1-3])\s*f|\bf\s*([1-3])""")
    private val floorWindowCodeRegex = Regex("""(?:^|[^0-9])([1-3])-0?([1-9]|1[0-5])(?=$|[^0-9])""")
    private val windowLabelRegex = Regex("""0?([1-9]|1[0-5])\s*号(?:窗口)?|[w#]\s*0?([1-9]|1[0-5])\b""")
    private val standaloneWindowRegex = Regex("""(?<![0-9a-z-])0?([1-9]|1[0-5])(?![0-9a-z-])""")

    private fun parseQuery(normalized: String): ParsedIndexQuery {
        var remaining = normalized
        var floorHint: Int? = null
        var windowHint: Int? = null

        val codeMatch = floorWindowCodeRegex.find(remaining)
        if (codeMatch != null) {
            floorHint = codeMatch.groupValues[1].toIntOrNull()
            windowHint = codeMatch.groupValues[2].toIntOrNull()
            remaining = remaining.replaceRange(codeMatch.range, " ")
        }

        if (floorHint == null) {
            val fMatch = floorRegex.find(remaining)
            if (fMatch != null) {
                val rawFloor = fMatch.groupValues[1]
                    .ifEmpty { fMatch.groupValues[2] }
                    .ifEmpty { fMatch.groupValues[3] }
                floorHint = parseFloorDigit(rawFloor)
                remaining = remaining.replaceRange(fMatch.range, " ")
            }
        }

        if (windowHint == null) {
            val wMatch = windowLabelRegex.find(remaining)
            if (wMatch != null) {
                val rawWin = wMatch.groupValues[1].ifEmpty { wMatch.groupValues[2] }
                windowHint = rawWin.toIntOrNull()?.takeIf { it in 1..STALLS_PER_FLOOR }
                remaining = remaining.replaceRange(wMatch.range, " ")
            }
        }

        if (windowHint == null) {
            val standalone = standaloneWindowRegex.find(remaining)
            if (standalone != null) {
                windowHint = standalone.groupValues[1].toIntOrNull()?.takeIf { it in 1..STALLS_PER_FLOOR }
                remaining = remaining.replaceRange(standalone.range, " ")
            }
        }

        val tokens = remaining
            .split(Regex("""[\s,，、·./|]+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val compactCode = normalized.replace(Regex("""[\s_-]+"""), "")
        return ParsedIndexQuery(
            raw = normalized,
            compactCode = compactCode,
            floorHint = floorHint,
            windowHint = windowHint,
            textTokens = tokens,
        )
    }

    private fun parseFloorDigit(raw: String): Int? = when (raw) {
        "1", "一" -> 1
        "2", "二" -> 2
        "3", "三" -> 3
        else -> null
    }

    private fun scoreStall(
        stall: FoodStall,
        canteen: FoodCanteen?,
        reviews: List<FoodReview>,
        query: ParsedIndexQuery,
    ): Int {
        val codeLower = stall.indexCode.lowercase()
        val compactStallCode = "${stall.canteenShortCode.lowercase()}${stall.floor}-${stall.windowNumber}"
        val compactStallCodePadded = "${stall.canteenShortCode.lowercase()}${stall.floor}-${stall.windowShortLabel.removeSuffix("号").padStart(2, '0')}"

        if (codeLower == query.raw ||
            codeLower.replace("-", "") == query.compactCode ||
            compactStallCode == query.compactCode ||
            compactStallCodePadded == query.compactCode
        ) {
            return 1000
        }

        if (query.floorHint != null && stall.floor != query.floorHint) return 0
        if (query.windowHint != null && stall.windowNumber != query.windowHint) return 0

        var score = 0
        if (query.floorHint != null) score += 40
        if (query.windowHint != null) score += 60

        for (token in query.textTokens) {
            val tokenScore = scoreTextToken(stall, canteen, reviews, token)
            if (tokenScore == 0) return 0
            score += tokenScore
        }

        return score
    }

    private fun scoreTextToken(
        stall: FoodStall,
        canteen: FoodCanteen?,
        reviews: List<FoodReview>,
        token: String,
    ): Int {
        if (stall.indexCode.lowercase().contains(token) || stall.id.lowercase().contains(token)) {
            return 120
        }
        val canteenAliases = canteen?.aliases.orEmpty()
        if (canteenAliases.any { it.lowercase() == token }) {
            return 100
        }
        if (stall.canteenName.lowercase().contains(token) ||
            stall.canteenShortCode.lowercase().contains(token) ||
            canteenAliases.any { it.lowercase().contains(token) }
        ) {
            return 80
        }
        if (stall.campus.label.lowercase().contains(token) ||
            stall.campus.shortLabel.lowercase().contains(token) ||
            stall.campus.code == token
        ) {
            return 50
        }
        if (stall.customName?.lowercase()?.contains(token) == true ||
            stall.windowLabel.lowercase().contains(token) ||
            stall.floorLabel.lowercase().contains(token) ||
            stall.floorShortLabel.lowercase() == token
        ) {
            return 60
        }
        if (reviews.any { review ->
                review.recommendedDish.lowercase().contains(token) ||
                    review.tags.any { tag -> tag.lowercase().contains(token) } ||
                    review.content.lowercase().contains(token)
            }
        ) {
            return 45
        }
        return 0
    }
}
