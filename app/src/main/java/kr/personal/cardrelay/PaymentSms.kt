package kr.personal.cardrelay

import java.security.MessageDigest
import java.text.Normalizer
import java.time.MonthDay
import java.time.Year

internal fun phone(input: String): String? {
    val number = input.trim().replace(Regex("[ ()-]"), "")
    if (!Regex("""\+?[0-9]{7,15}""").matches(number)) return null
    if (!number.startsWith("+82")) return number
    val national = number.drop(3)
    if (national.startsWith("0")) return null
    // 한국 대표번호에는 지역번호의 trunk prefix가 없다.
    return if (national.length == 8 && national.startsWith("1")) national else "0$national"
}

internal fun validRecipient(number: String) =
    Regex("""(?:010[0-9]{8}|01[16789][0-9]{7,8}|\+[1-9][0-9]{7,14})""").matches(number)

internal data class Config(
    val recipient: String = "",
    val sender: String = "",
    val approvals: Boolean = true,
    val cancellations: Boolean = true,
    val sim: Int = -1,
    val enabled: Boolean = false,
    val secondSender: String = "",
    val includeCumulative: Boolean = true,
) {
    fun valid(): Boolean = validRecipient(recipient) &&
        phone(sender) == sender && sender != recipient &&
        (secondSender.isEmpty() || phone(secondSender) == secondSender && secondSender != sender && secondSender != recipient) &&
        (approvals || cancellations) && sim >= 0
}

internal data class Payment(
    val kind: String, val amount: String, val merchant: String, val time: String, val cumulative: String? = null,
) {
    fun summary() = "$kind ${amount}원\n$merchant\n$time"

    fun smsText(): String {
        val total = cumulative ?: return summary()
        val text = "${summary()}\n누적 ${total}원"
        if (text.length <= 70) return text
        // Keep every field within one Unicode SMS by removing digit grouping.
        return "${copy(amount = amount.replace(",", "")).summary()}\n누적 ${total.replace(",", "")}원"
    }
}

internal object PaymentSms {
    private const val money = """(?:[1-9][0-9]{0,8}|[1-9][0-9]{0,2}(?:,[0-9]{3}){1,2})"""
    private const val status = """(?:해외[ \t]*)?(?:승인[ \t]*취소|승인|취소)"""
    private const val issuerName = """[가-힣A-Za-z0-9]{1,16}카드"""
    private val alertHeading = Regex("""\A(?:\[Web발신\]\s+)?알림[ \t]*\n\s*""")
    private val compactInstallment = Regex(
        """(?<=원)\s*\((?:일시불|[1-9][0-9]?개월)\)\s*(?=[0-9]{1,4}[-./월])"""
    )
    private val field = Regex(
        listOf(
            """(?:(?<issuerLabel>\[$issuerName\])|(?<issuer>$issuerName(?:[0-9]{4}|[ \t]*\([0-9]{4}\))?|[가-힣A-Za-z]{1,16}[0-9]{4}))(?<issuerStatus>$status)?""",
            """누적(?:\s*(?:(?:사용|이용)\s*)?(?:금액|액))?\s*:?\s*(?<cumulative>0|$money)\s*원""",
            """잔여\s*한도\s*:?\s*$money\s*원""",
            """(?:(?:결제|거래|이용|승인|취소)?\s*금액\s*:\s*)?(?:(?<wonAmount>-?$money)\s*원|(?:KRW\s+|₩\s*)(?<krwAmount>-?$money))""",
            """(?:(?:결제|거래|이용|승인|취소)?\s*(?:일시|시간)\s*:\s*)?""" +
                """(?:(?<year>[0-9]{4})(?:[-./]|년\s*))?(?<month>[0-9]{1,2})(?:[-./]|월\s*)(?<day>[0-9]{1,2})(?:\s*일)?\s+(?<hour>[0-9]{1,2}):(?<minute>[0-9]{2})""",
            """(?:(?:(?:거래|처리)\s*)?상태\s*:\s*|(?:결제|이용)\s*)?(?<status>$status)""",
            """\[Web발신\]|[가-힣][*＊][가-힣]?(?:님)?|일시불|[1-9][0-9]?개월""",
        ).joinToString("|", prefix = """(?<!\S)(?:""", postfix = """)(?!\S)""")
    )
    private val merchantLabel = Regex("""^(?:가맹점(?:명)?|상호|이용처|매장(?:명)?)\s*:\s*""")
    private val merchantName = Regex("""[가-힣A-Za-z0-9][가-힣A-Za-z0-9 ()&.·-]{0,23}""")
    private val sensitive = Regex(
        "인증|본인|로그인|비밀번호|비번|일회용|발급|보안|확인코드|코드번호|승인번호|" +
            "패스워드|씨비씨|시브이씨|otp|password|passcode|verify|verification|onetime|login|security|pin|cvc|cvv|code|코드",
        RegexOption.IGNORE_CASE
    )
    private val otherFields = Regex("누적|한도|잔액|누계|사용액|카드번호|승인|취소|회원|고객|거절|실패|차단|접수|예정|안내|문의|요청|전화번호|연락처|생년|주민|계좌|님|성명|명의|할부|일시불|신청|이용료|명세서|청구|[0-9]원")

    fun sensitive(body: String) = sensitive.containsMatchIn(
        Normalizer.normalize(body, Normalizer.Form.NFKC).replace(Regex("[^가-힣A-Za-z0-9]"), ""))

    fun parse(body: String): Payment? {
        if (body.length !in 1..512) return null
        val text = Normalizer.normalize(body, Normalizer.Form.NFKC).replace("\r\n", "\n")
            .replace('|', '\n').replace(';', '\n').trim()
            .replaceFirst(alertHeading, "").replace(compactInstallment, " ")
        if (sensitive(text)) return null
        val fields = field.findAll(text).toList()
        if (fields.count { it.groups["issuer"] != null } > 1 ||
            fields.count { it.groups["issuerLabel"] != null } > 1) return null
        val state = fields.mapNotNull { it.groups["issuerStatus"]?.value ?: it.groups["status"]?.value }
            .singleOrNull() ?: return null
        val kind = if (state.endsWith("취소")) "취소" else "승인"
        val amount = fields.mapNotNull { it.groups["wonAmount"]?.value ?: it.groups["krwAmount"]?.value }
            .singleOrNull() ?: return null
        if (amount.startsWith("-") && kind != "취소") return null
        val date = fields.singleOrNull { it.groups["month"] != null } ?: return null
        val year = date.groups["year"]?.value
        val month = date.groups["month"]!!.value.padStart(2, '0')
        val day = date.groups["day"]!!.value.padStart(2, '0')
        val hour = date.groups["hour"]!!.value.padStart(2, '0')
        val minute = date.groups["minute"]!!.value
        if (year == "0000" || year != null && month == "02" && day == "29" && !Year.isLeap(year.toLong())) return null
        if (month.toInt() !in 1..12 || day.toInt() !in 1..MonthDay.of(month.toInt(), 1).month.maxLength() ||
            hour.toInt() !in 0..23 || minute.toInt() !in 0..59) return null

        // 알려진 필드를 제외한 뒤 가맹점 후보가 하나로 남아야 한다.
        val merchantField = field.split(text).map { it.trim() }.filter { it.isNotEmpty() }.singleOrNull() ?: return null
        val merchant = merchantLabel.replaceFirst(merchantField, "")
        // 숫자 식별자나 추가 안내 문구가 섞인 가맹점은 필드 전체를 거절한다.
        if (merchant.length > 24 || !merchantName.matches(merchant.removeSuffix("*")) ||
            merchant.none { it.isLetter() } || merchant.count { it.isDigit() } >= 4 ||
            otherFields.containsMatchIn(merchant.replace(" ", ""))) return null
        val dayText = listOfNotNull(year, month, day).joinToString("/")
        val cumulative = fields.mapNotNull { it.groups["cumulative"]?.value }.singleOrNull()
        return Payment(kind, amount.removePrefix("-"), merchant, "$dayText $hour:$minute", cumulative)
    }
}

internal data class Segment(val origin: String, val timestamp: Long, val body: String)
internal data class Outgoing(val key: String, val text: String, val transaction: String, val fromNotification: Boolean)

internal const val SELF_TEST_PREFIX = "[수신테스트] "
internal const val SELF_TEST_DURATION = 5 * 60_000L

internal data class SelfTest(val sender: String, val recipient: String, val sim: Int, val body: String, val expiresAt: Long) {
    fun reply(parts: List<Segment>, now: Long): String? {
        if (expiresAt - now !in 1L..SELF_TEST_DURATION || !validRecipient(sender) || !validRecipient(recipient) || sim < 0) return null
        if (parts.size !in 1..10 || parts.any { phone(it.origin) != sender || it.timestamp <= 0 }) return null
        if (!body.startsWith(SELF_TEST_PREFIX) || parts.joinToString("") { it.body } != body) return null
        val payment = PaymentSms.parse(body.removePrefix(SELF_TEST_PREFIX)) ?: return null
        return "[테스트] ${payment.summary()}"
    }
}

internal fun prepare(
    config: Config, parts: List<Segment>, mmsId: Long? = null, fromNotification: Boolean = false,
): Outgoing? {
    if (!config.enabled || !config.valid() || parts.size !in 1..10) return null
    val sender = phone(parts.first().origin) ?: return null
    if (sender != config.sender && sender != config.secondSender) return null
    if (parts.any { phone(it.origin) != sender || it.body.isEmpty() || it.timestamp <= 0 }) return null
    val body = parts.joinToString("") { it.body }
    val payment = PaymentSms.parse(body) ?: return null
    if (payment.kind == "승인" && !config.approvals || payment.kind == "취소" && !config.cancellations) return null
    val timestamp = parts.first().timestamp
    val identity = when {
        mmsId != null -> "mms|$mmsId|$sender|$timestamp"
        fromNotification -> "notification|$sender|$timestamp|$body"
        else -> "$sender|$timestamp|$body"
    }
    val summary = payment.summary()
    val text = if (config.includeCumulative) payment.smsText() else summary
    return Outgoing(fingerprint(identity), text, fingerprint("$sender|$summary"), fromNotification)
}

internal fun prepareMms(config: Config, id: Long, message: Segment, subject: String): Outgoing? {
    if (id <= 0 || subject.length > 128 || PaymentSms.sensitive(subject)) return null
    return prepare(config, listOf(message), mmsId = id)
}

internal const val NOTIFICATION_WINDOW = 2 * 60_000L

internal fun prepareSamsungNotification(
    config: Config, senderUri: String?, timestamp: Long, body: String, now: Long,
): Outgoing? {
    if (senderUri == null || !senderUri.startsWith("tel:", ignoreCase = true) ||
        timestamp <= 0 || timestamp !in now - NOTIFICATION_WINDOW..now + 5_000L) return null
    return prepare(config, listOf(Segment(senderUri.substring(4), timestamp, body)), fromNotification = true)
}

private fun fingerprint(value: String) =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
