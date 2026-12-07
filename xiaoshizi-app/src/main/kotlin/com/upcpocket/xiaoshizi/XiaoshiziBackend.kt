package com.upcpocket.xiaoshizi

import android.content.Context
import android.util.Base64
import com.upcpocket.app.foodreview.FoodCampus
import com.upcpocket.app.foodreview.FoodCanteen
import com.upcpocket.app.foodreview.FoodReview
import com.upcpocket.app.foodreview.FoodReviewStore
import com.upcpocket.app.foodreview.FoodStall
import com.upcpocket.app.foodreview.FoodStallSummary
import com.upcpocket.app.foodreview.NewFoodReviewInput
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziAuthRepository
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziAuthSession
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziLoginRequest
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziRegisterRequest
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziUser
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class SchoolLogin(val url: String, val flowId: String, val verifier: String)

class XiaoshiziBackend(@Suppress("UNUSED_PARAMETER") context: Context, baseUrl: String) : AutoCloseable {
    private val api = XiaoshiziHttp(baseUrl)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val auth = RemoteAuth(api)
    private val food = RemoteFood(api, auth, scope)

    val authRepository: XiaoshiziAuthRepository = auth
    val foodReviewStore: FoodReviewStore = food
    val foodLoaded: StateFlow<Boolean> = food.loaded
    val demoCatalog: StateFlow<Boolean> = food.demo
    val foodError: StateFlow<String?> = food.error

    val selectedReviewsReady: StateFlow<Boolean> = food.selectedReady
    val selectedReviewsError: StateFlow<String?> = food.selectedError

    suspend fun refreshFood() = food.refreshCatalog()

    fun retrySelectedReviews() = food.retrySelectedReviews()

    suspend fun startSchoolLogin(): SchoolLogin {
        val randomness = ByteArray(32).also(SecureRandom()::nextBytes)
        val flags = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        val verifier = Base64.encodeToString(randomness, flags)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            flags,
        )
        val data = api.call("POST", "auth/cas/start", JSONObject().put("challenge", challenge))
        val loginUrl = data.getString("loginUrl")
        check(loginUrl.toHttpUrlOrNull()?.isHttps == true) { "学校登录地址无效" }
        return SchoolLogin(loginUrl, data.getString("flowId"), verifier)
    }

    suspend fun completeSchoolLogin(flow: SchoolLogin): Boolean {
        val data = api.call(
            "POST",
            "auth/cas/exchange",
            JSONObject().put("flowId", flow.flowId).put("verifier", flow.verifier),
        )
        return when (data.getString("status")) {
            "PENDING" -> false
            "COMPLETE" -> {
                auth.acceptSchoolSession(data.getJSONObject("session"))
                true
            }
            else -> error("无法识别学校登录状态")
        }
    }

    override fun close() {
        scope.cancel()
    }
}

private class XiaoshiziHttp(baseUrl: String) {
    private val base = baseUrl.toHttpUrlOrNull()?.newBuilder()?.apply {
        if (!baseUrl.endsWith("/")) addPathSegment("")
    }?.build()
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        token: String? = null,
        query: Map<String, String> = emptyMap(),
    ): JSONObject = withContext(Dispatchers.IO) {
        val url = checkNotNull(base) { "尚未配置食堂服务地址" }
            .newBuilder()
            .addPathSegments("api/xiaoshizi/v1/" + path)
            .apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        val content = when {
            body != null -> body.toString().toRequestBody("application/json".toMediaType())
            method == "POST" || method == "PUT" || method == "PATCH" ->
                "{}".toRequestBody("application/json".toMediaType())
            else -> null
        }
        val request = Request.Builder().url(url).method(method, content).apply {
            if (token != null) header("Authorization", "Bearer " + token)
        }.build()
        client.newCall(request).execute().use { response ->
            val envelope = response.body?.string()?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (!response.isSuccessful || envelope?.optBoolean("ok") != true) {
                throw FoodApiException(
                    response.code,
                    envelope?.optJSONObject("error")?.optString("message")
                        ?.takeIf(String::isNotBlank) ?: "食堂服务暂不可用",
                )
            }
            envelope.optJSONObject("data") ?: JSONObject()
        }
    }
}

private class FoodApiException(val status: Int, message: String) : IOException(message)

private class RemoteAuth(private val api: XiaoshiziHttp) : XiaoshiziAuthRepository {
    private val session = MutableStateFlow<XiaoshiziAuthSession?>(null)
    private val user = MutableStateFlow<XiaoshiziUser?>(null)
    private val listeners = CopyOnWriteArrayList<suspend (String, String) -> Unit>()
    private val lock = Mutex()
    private var refreshToken: String? = null
    override val currentSession = session.asStateFlow()
    override val currentUser = user.asStateFlow()

    override suspend fun register(request: XiaoshiziRegisterRequest) = result {
        lock.withLock {
            val body = JSONObject().put("username", request.username).put("password", request.password)
            if (request.nickname.isNotBlank()) body.put("nickname", request.nickname)
            accept(api.call("POST", "auth/register", body))
        }
    }

    override suspend fun login(request: XiaoshiziLoginRequest) = result {
        lock.withLock {
            accept(api.call("POST", "auth/login", JSONObject()
                .put("username", request.username).put("password", request.password)))
        }
    }

    suspend fun acceptSchoolSession(data: JSONObject) = lock.withLock { accept(data) }

    override suspend fun updateNickname(newNickname: String) = result {
        val updated = authorized { token ->
            api.call("PATCH", "users/me", JSONObject().put("nickname", newNickname), token).toUser()
        }
        lock.withLock {
            val current = session.value
            if (current?.user?.id == updated.id) {
                session.value = current.copy(user = updated)
                user.value = updated
            }
        }
        listeners.forEach { it(updated.id, updated.nickname) }
        updated
    }

    override suspend fun logout() {
        lock.withLock {
            val token = session.value?.token
            val refresh = refreshToken
            clear()
            if (token != null) result {
                api.call("POST", "auth/logout", JSONObject().put("refreshToken", refresh), token)
            }
        }
    }

    override fun addNicknameListener(listener: suspend (String, String) -> Unit) {
        listeners.add(listener)
    }

    suspend fun <T> authorized(
        required: Boolean = true,
        block: suspend (String?) -> T,
    ): T {
        val original = session.value
        if (original == null && required) error("请先登录")
        try {
            return block(original?.token)
        } catch (e: FoodApiException) {
            if (e.status != 401 || original == null) throw e
        }
        val renewed = lock.withLock {
            val current = session.value
            if (current == null || current.user.id != original.user.id) error("登录状态已变化，请重试")
            if (current.token != original.token) return@withLock current
            val refresh = refreshToken ?: error("请重新登录")
            try {
                accept(api.call("POST", "auth/refresh", JSONObject().put("refreshToken", refresh)))
            } catch (e: FoodApiException) {
                if (e.status == 401) clear()
                throw e
            }
        }
        return block(renewed.token)
    }

    private fun accept(data: JSONObject): XiaoshiziAuthSession {
        val next = XiaoshiziAuthSession(data.getJSONObject("user").toUser(), data.getString("accessToken"))
        refreshToken = data.getString("refreshToken")
        session.value = next
        user.value = next.user
        return next
    }

    private fun clear() {
        refreshToken = null
        session.value = null
        user.value = null
    }
}

private class RemoteFood(
    private val api: XiaoshiziHttp,
    private val auth: RemoteAuth,
    private val scope: CoroutineScope,
) : FoodReviewStore {
    override val selectedStallId = MutableStateFlow<String?>(null)
    private val reviews = MutableStateFlow<Map<String, List<FoodReview>>>(emptyMap())
    override val reviewsByStall = reviews.asStateFlow()
    override val currentUser = auth.currentUser
    private val canteens = MutableStateFlow<List<FoodCanteen>>(emptyList())
    private val summaries = MutableStateFlow<List<FoodStallSummary>>(emptyList())
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    private val mutableLoaded = MutableStateFlow(false)
    val loaded = mutableLoaded.asStateFlow()
    private val mutableDemo = MutableStateFlow(false)
    val demo = mutableDemo.asStateFlow()
    private val catalogLock = Mutex()
    private val reviewLock = Mutex()
    private val mutableSelectedReady = MutableStateFlow(false)
    val selectedReady = mutableSelectedReady.asStateFlow()
    private val mutableSelectedError = MutableStateFlow<String?>(null)
    val selectedError = mutableSelectedError.asStateFlow()

    init {
        scope.launch {
            var lastViewerId: String? = null
            combine(currentUser.map { it?.id }.distinctUntilChanged(), selectedStallId, ::Pair)
                .collectLatest { (viewerId, stallId) ->
                    if (lastViewerId != viewerId) {
                        reviews.value = emptyMap()
                        mutableSelectedReady.value = false
                        lastViewerId = viewerId
                    }
                    stallId?.let { loadReviews(it) }
                }
        }
        auth.addNicknameListener { id, nickname ->
            reviews.update { state ->
                state.mapValues { (_, items) ->
                    items.map { if (it.authorUserId == id) it.copy(authorNickname = nickname) else it }
                }
            }
        }
    }

    suspend fun refreshCatalog() {
        catalogLock.withLock {
            report {
                val catalog = api.call("GET", "food/catalog")
                val nextCanteens = catalog.getJSONArray("canteens").objects().map(JSONObject::toCanteen)
                val nextSummaries = catalog.getJSONArray("stalls").objects().map(JSONObject::toSummary)
                canteens.value = nextCanteens
                summaries.value = nextSummaries
                mutableDemo.value = catalog.getBoolean("demo")
                mutableLoaded.value = true
            }
        }
    }

    override fun selectStall(stallId: String?) {
        if (selectedStallId.value == stallId) return
        mutableSelectedReady.value = false
        mutableSelectedError.value = null
        selectedStallId.value = stallId
    }

    fun retrySelectedReviews() {
        val stallId = selectedStallId.value ?: return
        mutableSelectedError.value = null
        scope.launch { loadReviews(stallId) }
    }

    override fun canteensFor(campus: FoodCampus) = canteens.value.filter { it.campus == campus }

    override fun stallsFor(canteenId: String, floor: Int) =
        summaries.value.map { it.stall }.filter { it.canteenId == canteenId && it.floor == floor }

    override fun stallById(stallId: String) = summaries.value.firstOrNull { it.stall.id == stallId }?.stall

    override fun adjacentStall(stallId: String, delta: Int): FoodStall? {
        val current = stallById(stallId) ?: return null
        val floorStalls = stallsFor(current.canteenId, current.floor)
        return floorStalls.getOrNull(floorStalls.indexOf(current) + delta)
    }

    override fun observeStallSummary(stallId: String): Flow<FoodStallSummary?> =
        summaries.map { list -> list.firstOrNull { it.stall.id == stallId } }

    override fun observeStallSummaries(canteenId: String, floor: Int) =
        summaries.map { list -> list.filter { it.stall.canteenId == canteenId && it.stall.floor == floor } }

    override fun searchStallSummaries(query: String, campusFilter: FoodCampus?) =
        summaries.map { list ->
            val words = query.trim().split(Regex("\\s+")).filter(String::isNotBlank)
            list.filter { summary ->
                val stall = summary.stall
                val searchable = listOf(
                    stall.indexCode, stall.displayTitle, stall.breadcrumb,
                    stall.floorShortLabel + stall.windowLabel, summary.topTags.joinToString(" "),
                )
                (campusFilter == null || stall.campus == campusFilter) &&
                    words.all { word -> searchable.any { it.contains(word, ignoreCase = true) } }
            }
        }

    override fun observeReviews(stallId: String) = reviews.map { it[stallId].orEmpty() }

    override suspend fun submitReview(input: NewFoodReviewInput) = result {
        val created = auth.authorized { token ->
            val body = JSONObject().put("rating", input.rating).put("content", input.content)
                .put("recommendedDish", input.recommendedDish).put("tags", JSONArray(input.tags))
            api.call("POST", "food/stalls/" + input.stallId + "/reviews", body, token).toReview()
        }
        loadReviews(input.stallId)
        refreshCatalog()
        created
    }

    override suspend fun toggleLike(reviewId: String) {
        val review = reviews.value.values.asSequence().flatten().find { it.id == reviewId } ?: return
        val updated = result {
            auth.authorized { token ->
                api.call(if (review.isLiked) "DELETE" else "PUT", "food/reviews/" + review.id + "/like", token = token)
            }
        }
        updated.onSuccess { loadReviews(review.stallId) }
            .onFailure { mutableSelectedError.value = it.message ?: "点赞失败" }
    }

    override suspend fun deleteReview(reviewId: String) = result {
        val stallId = reviews.value.values.asSequence().flatten().find { it.id == reviewId }?.stallId
        auth.authorized { token -> api.call("DELETE", "food/reviews/" + reviewId, token = token) }
        if (stallId != null) loadReviews(stallId)
        refreshCatalog()
    }

    override fun canManageReview(review: FoodReview) = review.authorUserId != null && currentUser.value?.id == review.authorUserId

    private suspend fun loadReviews(stallId: String) {
        reviewLock.withLock {
            result {
                val userId = auth.currentUser.value?.id
                val page = auth.authorized(required = false) { token ->
                    api.call("GET", "food/stalls/" + stallId + "/reviews", token = token, query = mapOf("limit" to "50"))
                }
                val items = page.getJSONArray("items").objects().map(JSONObject::toReview)
                if (auth.currentUser.value?.id == userId) {
                    reviews.update { it + (stallId to items) }
                    if (selectedStallId.value == stallId) {
                        mutableSelectedReady.value = true
                        mutableSelectedError.value = null
                    }
                }
            }.onFailure {
                if (selectedStallId.value == stallId) {
                    mutableSelectedError.value = it.message ?: "评价加载失败"
                }
            }
        }
    }

    private suspend fun report(block: suspend () -> Unit) {
        result { block() }.fold(
            onSuccess = { mutableError.value = null },
            onFailure = { mutableError.value = it.message ?: "请求食堂服务失败" },
        )
    }
}

private suspend fun <T> result(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: FoodApiException) {
    Result.failure(e)
} catch (e: IOException) {
    Result.failure(IOException("无法连接食堂服务，请检查网络"))
} catch (e: org.json.JSONException) {
    Result.failure(IllegalStateException("食堂服务返回的数据格式有误"))
} catch (e: Exception) {
    Result.failure(e)
}

private fun JSONObject.toUser() =
    XiaoshiziUser(getString("id"), getString("username"), getString("nickname"), getLong("createdAtMillis"))

private fun JSONObject.toCanteen() = FoodCanteen(
    getString("id"), FoodCampus.valueOf(getString("campus")), getString("name"),
    getString("shortCode"), getInt("floorCount"), optJSONArray("aliases").strings(),
)

private fun JSONObject.toSummary(): FoodStallSummary {
    val stall = FoodStall(
        getString("id"), FoodCampus.valueOf(getString("campus")), getString("canteenId"),
        getString("canteenName"), getString("canteenShortCode"), getInt("floor"), getInt("windowNumber"),
        getString("indexCode"), nullableString("customName"),
    )
    return FoodStallSummary(
        stall, getInt("reviewCount"), if (isNull("averageRating")) null else getDouble("averageRating"),
        optJSONArray("topTags").strings(), nullableString("latestReviewPreview"),
    )
}

private fun JSONObject.toReview() = FoodReview(
    getString("id"), getString("stallId"), getInt("rating"), getString("content"),
    optString("recommendedDish"), optJSONArray("tags").strings(), nullableString("authorUserId"),
    getString("authorNickname"), getInt("likeCount"), getBoolean("isLiked"), getLong("createdAtMillis"),
)

private fun JSONObject.nullableString(name: String): String? = if (isNull(name)) null else getString(name)
private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
private fun JSONArray?.strings(): List<String> = this?.let { (0 until length()).map(::getString) }.orEmpty()
