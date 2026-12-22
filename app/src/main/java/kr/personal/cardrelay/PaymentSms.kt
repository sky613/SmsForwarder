package kr.personal.cardrelay

import java.security.MessageDigest
import java.text.Normalizer
import java.time.MonthDay

internal fun phone(input: String): String? {
    val number = input.trim().replace(Regex("[ ()-]"), "")
    if (!Regex("""\+?[0-9]{7,15}""").matches(number)) return null
    if (!number.startsWith("+82")) return number
    val national = number.drop(3)
    if (national.startsWith("0")) return null
    // 한국 대표번호에는 지역번호의 trunk prefix가 없다.
    return if (national.length == 8 && national.startsWith("1")) national else "0$national"
}

internal data class Config(
    val recipient: String = "",
    val sender: String = "",
    val approvals: Boolean = true,
    val cancellations: Boolean = true,
    val sim: Int = -1,
    val enabled: Boolean = false,
    val secondSender: String = "",
    val cardApp: String = "",
) {
    fun valid(): Boolean = Regex("""(?:010[0-9]{8}|01[16789][0-9]{7,8}|\+[1-9][0-9]{7,14})""").matches(recipient) &&
        phone(sender) == sender && sender != recipient &&
        (secondSender.isEmpty() || phone(secondSender) == secondSender && secondSender != sender && secondSender != recipient) &&
        (cardApp.isEmpty() || Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+""").matches(cardApp)) &&
        (approvals || cancellations) && sim >= 0
}

internal data class Payment(val kind: String, val amount: String, val merchant: String, val time: String) {
    fun summary() = "$kind ${amount}원\n$merchant\n$time"
}

internal object PaymentSms {
    private const val money = """(?:[1-9][0-9]{0,8}|[1-9][0-9]{0,2}(?:,[0-9]{3}){1,2})"""
    private const val status = """승인[ \t]*취소|승인|취소"""
    private const val issuerName = """[가-힣A-Za-z0-9]{1,16}카드"""
    private val field = Regex(
        listOf(
            """(?<issuer>\[$issuerName\]|$issuerName(?:[0-9]{4}|[ \t]*\([0-9]{4}\))?|[가-힣A-Za-z]{1,16}[0-9]{4})(?:[ \t]*(?<issuerStatus>$status))?""",
            """(?:(?:거래\s*)?상태\s*:\s*|결제\s+)?(?<status>$status)""",
            """(?:(?:결제\s*)?금액\s*:\s*)?(?<amount>$money)\s*원""",
            """(?:(?:결제\s*|거래\s*)?(?:일시|시간)\s*:\s*)?(?<month>[0-9]{2})/(?<day>[0-9]{2})\s+(?<hour>[0-9]{2}):(?<minute>[0-9]{2})""",
            """(?:누적(?:\s*사용액)?|잔여\s*한도)\s*:?\s*$money\s*원""",
            """\[Web발신\]|[가-힣][*＊][가-힣]?(?:님)?|일시불|[1-9][0-9]?개월""",
        ).joinToString("|", prefix = """(?<!\S)(?:""", postfix = """)(?!\S)""")
    )
    private val merchantLabel = Regex("""^(?:가맹점(?:명)?|상호)\s*:\s*""")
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
        val text = Normalizer.normalize(body, Normalizer.Form.NFKC).replace("\r\n", "\n").trim()
        if (sensitive(text)) return null
        val fields = field.findAll(text).toList()
        if (fields.count { it.groups["issuer"] != null } > 1) return null
        val state = fields.mapNotNull { it.groups["issuerStatus"]?.value ?: it.groups["status"]?.value }
            .singleOrNull() ?: return null
        val amount = fields.mapNotNull { it.groups["amount"]?.value }.singleOrNull() ?: return null
        val date = fields.singleOrNull { it.groups["month"] != null } ?: return null
        val month = date.groups["month"]!!.value
        val day = date.groups["day"]!!.value
        val hour = date.groups["hour"]!!.value
        val minute = date.groups["minute"]!!.value
        if (month.toInt() !in 1..12 || day.toInt() !in 1..MonthDay.of(month.toInt(), 1).month.maxLength() ||
            hour.toInt() !in 0..23 || minute.toInt() !in 0..59) return null

        // 알려진 필드를 제외한 뒤 가맹점 후보가 하나로 남아야 한다.
        val merchantField = field.split(text).map { it.trim() }.filter { it.isNotEmpty() }.singleOrNull() ?: return null
        val merchant = merchantLabel.replaceFirst(merchantField, "")
        // 숫자 식별자나 추가 안내 문구가 섞인 가맹점은 필드 전체를 거절한다.
        if (!merchantName.matches(merchant) || merchant.none { it.isLetter() } || merchant.count { it.isDigit() } >= 4 ||
            otherFields.containsMatchIn(merchant.replace(" ", ""))) return null
        val kind = if (state == "승인") "승인" else "취소"
        return Payment(kind, amount, merchant, "$month/$day $hour:$minute")
    }
}

internal data class Segment(val origin: String, val timestamp: Long, val body: String)
// event: 이 경로로 보낸 거래 표시, otherEvent: 다른 경로(문자↔푸시)가 이미 보낸 같은 거래 표시.
internal data class Outgoing(val key: String, val text: String, val event: String, val otherEvent: String)

internal fun prepare(config: Config, parts: List<Segment>): Outgoing? {
    if (!config.enabled || !config.valid() || parts.size !in 1..10) return null
    val sender = phone(parts.first().origin) ?: return null
    if (sender != config.sender && sender != config.secondSender) return null
    if (parts.any { phone(it.origin) != sender || it.body.isEmpty() || it.timestamp <= 0 }) return null
    val body = parts.joinToString("") { it.body }
    val payment = PaymentSms.parse(body) ?: return null
    return outgoing(config, payment, "$sender|${parts.first().timestamp}|$body", "sms", "push")
}

// 지정한 카드사 앱의 푸시 알림. 제목에 상태가 있는 양식을 먼저 보고, 제목이 안전할 때만 본문 단독으로 다시 본다.
internal fun preparePush(config: Config, packageName: String, title: String, text: String): Outgoing? {
    if (!config.enabled || !config.valid() || config.cardApp.isEmpty() || packageName != config.cardApp) return null
    if (title.length > 128 || PaymentSms.sensitive(title)) return null
    val payment = PaymentSms.parse("$title\n$text") ?: PaymentSms.parse(text) ?: return null
    // 앱이 같은 알림을 다시 게시해도 내용이 같으면 한 번만 보낸다.
    return outgoing(config, payment, "push|$packageName|$title|$text", "push", "sms")
}

private fun outgoing(config: Config, payment: Payment, identity: String, source: String, other: String): Outgoing? {
    if (payment.kind == "승인" && !config.approvals || payment.kind == "취소" && !config.cancellations) return null
    // 가맹점 표기는 문자와 푸시가 다를 수 있어 상태·금액·거래 시각만으로 같은 거래를 판단한다.
    // 같은 경로 안의 동일 금액·동일 분 거래는 막지 않고 다른 경로의 사본만 막는다.
    val event = "${payment.kind}|${payment.amount}|${payment.time}"
    return Outgoing(sha256(identity), payment.summary(), sha256("$source|$event"), sha256("$other|$event"))
}

private fun sha256(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }
