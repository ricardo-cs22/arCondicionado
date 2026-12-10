package br.com.ricardo.arcondicionado.cloud

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class CloudException(message: String, val wrongLogin: Boolean = false) : IOException(message)

/** Aparelho cadastrado na conta Daikin Smart AC. */
data class CloudThing(
    val id: String,
    val name: String,
    /** Mesma chave AES do controle local (serve para casar com o local.properties). */
    val secretKey: String,
    val apn: String,
)

/**
 * Nuvem do app "Daikin Smart AC" (Brasil): login AWS Cognito (SRP) → lista de aparelhos na API
 * da iotalabs → credenciais da AWS (Cognito Identity) → "shadow" do aparelho por MQTT na AWS IoT.
 * Não é API pública: os identificadores são os do app oficial (ver AGENTS.md, seção 4.8).
 */
class DaikinCloud(context: Context) {
    private val store = SecureStore(context)
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    private val mutex = Mutex()
    private var idToken: String? = null
    private var accessToken: String? = null
    private var tokenExpiresAt = 0L
    private var aws: AwsCredentials? = null
    private var mqtt: MqttWebSocket? = null
    private var mqttThings: Set<String> = emptySet()
    private var cachedThings: List<CloudThing>? = null

    val email: String? get() = store.get("email")
    val loggedIn: Boolean get() = store.get("refresh") != null || store.get("password") != null

    /* ------------------------------------------------------------------ Login */

    suspend fun login(email: String, password: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val result = srpLogin(email.trim(), password)
            store.put(
                mapOf(
                    "email" to email.trim(),
                    "password" to password,
                    "refresh" to result.refresh,
                    "client" to result.clientId,
                    "user" to result.userId,
                )
            )
            cachedThings = null
        }
    }

    fun logout() {
        store.clear()
        idToken = null
        accessToken = null
        aws = null
        cachedThings = null
        mqtt?.close()
        mqtt = null
    }

    private data class LoginResult(val refresh: String?, val clientId: String, val userId: String)

    private fun srpLogin(email: String, password: String): LoginResult {
        var last: CloudException? = null
        for (client in CLIENTS) {
            try {
                return srpLogin(email, password, client)
            } catch (e: CloudException) {
                if (e.wrongLogin) throw e
                last = e
                Log.w(TAG, "cliente ${client.id.take(5)} falhou: ${e.message}")
            }
        }
        throw last ?: CloudException("Falha no login")
    }

    private fun srpLogin(email: String, password: String, client: AppClient): LoginResult {
        val srp = CognitoSrp(USER_POOL_ID.substringAfter('_'))
        val init = cognito(
            "InitiateAuth",
            JSONObject()
                .put("AuthFlow", "USER_SRP_AUTH")
                .put("ClientId", client.id)
                .put("AuthParameters", JSONObject().apply {
                    put("USERNAME", email)
                    put("SRP_A", srp.srpA)
                    client.secretHash(email)?.let { put("SECRET_HASH", it) }
                }),
        )
        if (init.optString("ChallengeName") != "PASSWORD_VERIFIER") {
            throw CloudException("Desafio inesperado: ${init.optString("ChallengeName")}")
        }
        val params = init.getJSONObject("ChallengeParameters")
        val userId = params.getString("USER_ID_FOR_SRP")
        val answers = srp.challengeResponse(
            userId = userId,
            password = password,
            srpB = params.getString("SRP_B"),
            salt = params.getString("SALT"),
            secretBlock = params.getString("SECRET_BLOCK"),
        )
        val responses = JSONObject()
        answers.forEach { (k, v) -> responses.put(k, v) }
        client.secretHash(userId)?.let { responses.put("SECRET_HASH", it) }
        val done = cognito(
            "RespondToAuthChallenge",
            JSONObject()
                .put("ChallengeName", "PASSWORD_VERIFIER")
                .put("ClientId", client.id)
                .put("ChallengeResponses", responses),
        )
        val auth = done.optJSONObject("AuthenticationResult")
            ?: throw CloudException("A conta pediu uma etapa extra (${done.optString("ChallengeName")}). Entre pelo app do celular.")
        keepTokens(auth)
        return LoginResult(auth.optString("RefreshToken").ifEmpty { null }, client.id, userId)
    }

    private fun keepTokens(auth: JSONObject) {
        idToken = auth.getString("IdToken")
        accessToken = auth.getString("AccessToken")
        tokenExpiresAt = System.currentTimeMillis() + auth.optLong("ExpiresIn", 3600) * 1000
        aws = null
    }

    /** IdToken válido: usa o atual, renova com o refresh token ou, em último caso, entra de novo com a senha. */
    private fun ensureTokens() {
        if (idToken != null && System.currentTimeMillis() < tokenExpiresAt - 5 * 60_000) return
        val refresh = store.get("refresh")
        val clientId = store.get("client")
        val client = CLIENTS.firstOrNull { it.id == clientId }
        if (refresh != null && client != null) {
            try {
                val res = cognito(
                    "InitiateAuth",
                    JSONObject()
                        .put("AuthFlow", "REFRESH_TOKEN_AUTH")
                        .put("ClientId", client.id)
                        .put("AuthParameters", JSONObject().apply {
                            put("REFRESH_TOKEN", refresh)
                            store.get("user")?.let { u -> client.secretHash(u)?.let { put("SECRET_HASH", it) } }
                        }),
                )
                keepTokens(res.getJSONObject("AuthenticationResult"))
                return
            } catch (e: CloudException) {
                Log.w(TAG, "refresh falhou: ${e.message}")
            }
        }
        val email = store.get("email")
        val password = store.get("password")
        if (email == null || password == null) throw CloudException("Entre com a conta Daikin", wrongLogin = true)
        val result = srpLogin(email, password)
        store.put(mapOf("refresh" to result.refresh, "client" to result.clientId, "user" to result.userId))
    }

    private fun cognito(action: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("https://cognito-idp.$REGION.amazonaws.com/")
            .header("X-Amz-Target", "AWSCognitoIdentityProviderService.$action")
            .post(body.toString().toRequestBody(AMZ_JSON))
            .build()
        return awsCall(request)
    }

    private fun identity(action: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("https://cognito-identity.$REGION.amazonaws.com/")
            .header("X-Amz-Target", "AWSCognitoIdentityService.$action")
            .post(body.toString().toRequestBody(AMZ_JSON))
            .build()
        return awsCall(request)
    }

    private fun awsCall(request: Request): JSONObject {
        http.newCall(request).execute().use { res ->
            val text = res.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (res.isSuccessful) return json
            val type = json.optString("__type").substringAfterLast('#')
            Log.w(TAG, "Cognito ${res.code}: $type - ${json.optString("message")}")
            val wrong = type in setOf(
                "NotAuthorizedException", "UserNotFoundException",
                "UserNotConfirmedException", "PasswordResetRequiredException",
            )
            throw CloudException(
                when (type) {
                    "NotAuthorizedException", "UserNotFoundException" -> "E-mail ou senha incorretos"
                    "PasswordResetRequiredException" -> "A Daikin pediu troca de senha. Use o app do celular."
                    "TooManyRequestsException" -> "Muitas tentativas. Espere um pouco."
                    else -> "$type ${json.optString("message")}".trim().ifEmpty { "Erro ${res.code}" }
                },
                wrongLogin = wrong,
            )
        }
    }

    /* ------------------------------------------------------------------ Aparelhos */

    suspend fun things(): List<CloudThing> = mutex.withLock {
        withContext(Dispatchers.IO) {
            cachedThings ?: loadThings().also { cachedThings = it }
        }
    }

    private fun loadThings(): List<CloudThing> {
        ensureTokens()
        val claims = jwtClaims(idToken!!)
        val names = listOfNotNull(claims.optString("sub").ifEmpty { null }, store.get("user"),
            claims.optString("cognito:username").ifEmpty { null }).distinct()
        var lastError = "Nenhum aparelho na conta"
        for (userName in names) {
            val body = JSONObject()
                .put("request_type", "GET_THING_INFO")
                .put("user_name", userName)
                .put("access_token", accessToken)
                .put("json_request", JSONObject())
            val res = daikinPost("/devices/thinginfo/managething", body)
            val things = res.optJSONObject("json_response")?.optJSONArray("things")
            if (res.optInt("status", -1) != 0 || things == null || things.length() == 0) {
                lastError = res.optString("message").ifEmpty { lastError }
                continue
            }
            return (0 until things.length()).map { i ->
                val t = things.getJSONObject(i)
                val meta = t.optJSONObject("thing_metadata") ?: JSONObject()
                CloudThing(
                    id = t.getString("thing_id"),
                    name = meta.optString("thing_name").ifEmpty { t.optString("model_name") },
                    secretKey = meta.optString("thing_secret_key"),
                    apn = meta.optString("thing_apn"),
                )
            }
        }
        throw CloudException(lastError)
    }

    private fun daikinPost(path: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("https://$DAIKIN_HOST$path")
            .header("Authorization", idToken!!)
            .header("User-Agent", "okhttp/5.0.0-alpha.2")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(request).execute().use { res ->
            val text = res.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (res.code == 401 || res.code == 403) {
                idToken = null
                throw CloudException("Sessão da nuvem expirou")
            }
            if (!res.isSuccessful) throw CloudException(json.optString("message").ifEmpty { "Erro ${res.code} na nuvem" })
            return json
        }
    }

    /* ------------------------------------------------------------------ Shadow (MQTT) */

    /** Estado relatado pelo aparelho, no mesmo formato do controle local ({"port1":{...}}). */
    suspend fun read(thingId: String): JSONObject = mutex.withLock {
        withContext(Dispatchers.IO) {
            val doc = request(thingId, "get", JSONObject())
            doc.optJSONObject("state")?.optJSONObject("reported") ?: throw CloudException("Aparelho sem estado na nuvem")
        }
    }

    /** Envia {"port1": {...}} como estado desejado (o app oficial marca "src": 5). */
    suspend fun send(thingId: String, port1: JSONObject) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val desired = JSONObject().put("port1", port1).put("src", 5)
            request(thingId, "update", JSONObject().put("state", JSONObject().put("desired", desired)))
            Unit
        }
    }

    fun disconnect() {
        mqtt?.close()
        mqtt = null
    }

    private suspend fun request(thingId: String, op: String, body: JSONObject): JSONObject {
        val token = UUID.randomUUID().toString().take(16)
        try {
            val conn = connection(thingId)
            // Descarta mensagens antigas que sobraram no canal.
            while (conn.messages.tryReceive().isSuccess) Unit
            conn.publish("\$aws/things/$thingId/shadow/$op", body.put("clientToken", token).toString())
            return withTimeout(10_000) { awaitReply(conn, op, token) }
        } catch (e: TimeoutCancellationException) {
            disconnect()
            throw CloudException("Sem resposta da nuvem")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            disconnect()
            Log.w(TAG, "shadow $op falhou: ${e.message}")
            throw if (e is IOException) e else CloudException("Sem resposta da nuvem")
        }
    }

    private suspend fun awaitReply(conn: MqttWebSocket, op: String, token: String): JSONObject {
        while (true) {
            val msg = conn.messages.receive()
            val json = runCatching { JSONObject(String(msg.payload, Charsets.UTF_8)) }.getOrNull() ?: continue
            if (json.optString("clientToken") != token) continue
            if (msg.topic.endsWith("/$op/accepted")) return json
            if (msg.topic.endsWith("/$op/rejected")) throw CloudException("Nuvem recusou: ${json.optString("message")}")
        }
    }

    private suspend fun connection(thingId: String): MqttWebSocket {
        val things = (cachedThings?.map { it.id }?.toSet() ?: emptySet()) + thingId
        val current = mqtt
        val creds = aws
        if (current != null && !current.closed && things == mqttThings && creds != null &&
            System.currentTimeMillis() < creds.expiresAtMs - 60_000
        ) return current
        disconnect()
        val credentials = awsCredentials()
        val conn = MqttWebSocket(http)
        val topics = things.flatMap { id ->
            listOf("get", "update").flatMap { op ->
                listOf("accepted", "rejected").map { "\$aws/things/$id/shadow/$op/$it" }
            }
        }
        conn.open(SigV4.presignMqttUrl(IOT_HOST, REGION, credentials), UUID.randomUUID().toString(), topics)
        mqtt = conn
        mqttThings = things
        return conn
    }

    private fun awsCredentials(): AwsCredentials {
        aws?.takeIf { System.currentTimeMillis() < it.expiresAtMs - 60_000 }?.let { return it }
        ensureTokens()
        val logins = JSONObject().put("cognito-idp.$REGION.amazonaws.com/$USER_POOL_ID", idToken)
        val id = identity("GetId", JSONObject().put("IdentityPoolId", IDENTITY_POOL_ID).put("Logins", logins))
            .getString("IdentityId")
        val c = identity("GetCredentialsForIdentity", JSONObject().put("IdentityId", id).put("Logins", logins))
            .getJSONObject("Credentials")
        return AwsCredentials(
            accessKeyId = c.getString("AccessKeyId"),
            secretKey = c.getString("SecretKey"),
            sessionToken = c.getString("SessionToken"),
            expiresAtMs = (c.getDouble("Expiration") * 1000).toLong(),
        ).also { aws = it }
    }

    private data class AppClient(val id: String, val secret: String?) {
        fun secretHash(username: String): String? = secret?.let {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(it.toByteArray(), "HmacSHA256")) }
            Base64.getEncoder().encodeToString(mac.doFinal((username + id).toByteArray()))
        }
    }

    companion object {
        private const val TAG = "AcNuvem"
        const val REGION = "us-east-1"
        const val USER_POOL_ID = "us-east-1_s6T1EfUgP"
        const val IDENTITY_POOL_ID = "us-east-1:656722e8-449d-43c5-958b-987700bc70e8"
        const val IOT_HOST = "a2zl28lcjjddi3-ats.iot.us-east-1.amazonaws.com"
        const val DAIKIN_HOST = "dmb.iotalabs.co.in"

        // Clientes do app oficial: o primeiro (Amplify) não tem segredo; o segundo é o fallback.
        private val CLIENTS = listOf(
            AppClient("2tl54vtfepvo3nu23um3c6rjs9", null),
            AppClient("2ut21oh12e4gb6t5f8g87ls0t3", "dtof6slltmbet3gic9o1cgirur7ietd4mqtklt9r0ld5h902la2"),
        )
        private val AMZ_JSON = "application/x-amz-json-1.1".toMediaType()

        fun jwtClaims(jwt: String): JSONObject = runCatching {
            JSONObject(String(Base64.getUrlDecoder().decode(jwt.split('.')[1].trimEnd('=')), Charsets.UTF_8))
        }.getOrElse { JSONObject() }
    }
}
