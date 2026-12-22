package kr.personal.cardrelay

import org.junit.Assert.*
import org.junit.Test

class PaymentSmsTest {
    private val config = Config("01000000000", "15880000", sim = 42, enabled = true)
    private val sample = """
        [Web발신]
        삼성1234승인
        김*수님
        12,300원 일시불
        03/14 09:08
        봄빛 문구점
        누적 240,800원
        잔여한도 500,000원
    """.trimIndent()
    private fun parts(body: String, origin: String = "1588-0000", timestamp: Long = 1000) =
        listOf(Segment(origin, timestamp, body))

    @Test fun approvalHasOnlyPaymentFields() {
        assertEquals("승인 12,300원\n봄빛 문구점\n03/14 09:08", prepare(config, parts(sample))?.text)
    }

    @Test fun cancellationAndTypePreferences() {
        for (kind in listOf("취소", "승인취소")) {
            val sms = parts(sample.replace("승인", kind))
            assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08", prepare(config, sms)?.text)
            assertNull(prepare(config.copy(cancellations = false), sms))
        }
        assertNull(prepare(config.copy(approvals = false), parts(sample)))
    }

    @Test fun parsesPaymentFieldsInDifferentOrdersAndAcrossLineBreaks() {
        val approval = """
            [Web발신]
            [삼성카드]
            가맹점: 봄빛 문구점
            거래 일시: 03/14
            09:08
            누적 사용액: 240,800원
            결제 금액: 12,300원
            상태: 승인
        """.trimIndent()
        val cancellation = "03/14 09:08 봄빛 문구점 삼성카드 12,300원 결제 승인 취소"
        assertEquals("승인 12,300원\n봄빛 문구점\n03/14 09:08", prepare(config, parts(approval))?.text)
        assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08", prepare(config, parts(cancellation))?.text)
        assertNull(prepare(config.copy(cancellations = false), parts(cancellation)))
    }

    @Test fun reorderedFieldsStillRejectAmbiguousPaymentsAndOtp() {
        val payment = "[삼성카드]\n봄빛 문구점\n03/14 09:08\n12,300원\n승인"
        for (body in listOf("$payment\n1,000원", "$payment\n03/14 09:09", "$payment\n취소",
            "$payment\n다른 가맹점", "$payment\n인증 번호 123456", "$payment\nＯ Ｔ Ｐ 123456",
            payment.replace("12,300원", "누적 사용액: 12,300원"),
            payment.replace("봄빛 문구점", "신용카드 알림 신청 완료"))) {
            assertNull(body, PaymentSms.parse(body))
        }
    }

    @Test fun acceptsOtherCardIssuersAndMessagesWithoutIssuerNames() {
        val cases = listOf(
            "[KB국민카드] 승인" to "승인",
            "현대카드(1234)취소" to "취소",
            "테스트카드 승인" to "승인",
            "승인" to "승인",
        )
        for ((header, kind) in cases) {
            val body = "$header\n12,300원\n03/14 09:08\n봄빛 문구점"
            assertEquals("$kind 12,300원\n봄빛 문구점\n03/14 09:08", prepare(config, parts(body))?.text)
            assertNull(prepare(config, parts(body, "15990000")))
            assertNull(prepare(config, parts("$body\n인증번호 123456")))
            assertNull(prepare(config, parts("$body\nOTP 123456")))
        }
    }

    @Test fun differentSenderOrMixedPartsNeverMatch() {
        assertNull(prepare(config, parts(sample, "9915880000")))
        assertNull(prepare(config, listOf(Segment("15880000", 1000, sample.take(13)),
            Segment("15990000", 1000, sample.drop(13)))))
        assertEquals(prepare(config, parts(sample)), prepare(config, parts(sample, "+82 1588-0000")))
        assertEquals("01000000000", phone("+82 10-0000-0000"))
        assertNull(phone("은행15880000"))
    }

    @Test fun sensitiveAndAmbiguousContentIsRejected() {
        for (token in listOf("인증번호", "ＯＴＰ", "O T P", "본인 확인", "로그인", "비밀번호",
            "카드 발급", "승인번호", "verification code", "CVC")) {
            assertNull(PaymentSms.parse(sample.replace("봄빛 문구점", token)))
            assertNull(PaymentSms.parse("$sample\n$token 123456"))
        }
        for (field in listOf("123456", "봄빛 12 34 56", "김민수님", "010-0000-0000", "잔여한도",
            "카드번호 1234", "가게\n추가 안내", "http://example.invalid")) {
            assertNull(PaymentSms.parse(sample.replace("봄빛 문구점", field)))
        }
    }

    @Test fun acceptsEitherRegisteredSenderAndKeepsTheirDuplicateKeysSeparate() {
        val withSecondSender = config.copy(secondSender = "15990000")
        val primary = requireNotNull(prepare(withSecondSender, parts(sample)))
        val secondary = requireNotNull(prepare(withSecondSender, parts(sample, "+82 1599-0000")))
        assertEquals(prepare(config, parts(sample)), primary)
        assertEquals(primary.text, secondary.text)
        assertNotEquals(primary.key, secondary.key)
        assertNull(prepare(withSecondSender, parts(sample, "15990001")))
        assertNull(prepare(config, parts(sample, "15990000")))
        assertNull(prepare(withSecondSender, parts(sample.take(17)) + parts(sample.drop(17), "15990000")))
    }

    @Test fun rejectsInvalidOrConflictingSecondSender() {
        assertTrue(config.copy(secondSender = "").valid())
        assertFalse(config.copy(secondSender = "123").valid())
        assertFalse(config.copy(secondSender = config.sender).valid())
        assertFalse(config.copy(secondSender = config.recipient).valid())
    }

    @Test fun rejectsGeneralSmsMissingFieldsInvalidAmountAndImpossibleDate() {
        for (body in listOf("삼성카드 이번 달 명세서가 도착했습니다.", "오늘도 좋은 하루 되세요.",
            sample.replace("12,300원", ""), sample.replace("12,300원", "1,23원"),
            sample.replace("12,300원", "0원"), sample.replace("봄빛 문구점\n", ""),
            sample.replace("03/14", "02/30"), sample.replace("09:08", "24:08"),
            sample.replace("승인", "승인거절"))) {
            assertNull(PaymentSms.parse(body))
        }
    }

    @Test fun multipartIsJoinedBeforeFiltering() {
        val all = prepare(config, parts(sample))
        assertNotNull(all)
        val split = listOf(Segment("15880000", 1000, sample.take(17)), Segment("1588-0000", 1001, sample.drop(17)))
        assertEquals(all, prepare(config, split))
        val bad = sample.replace("봄빛 문구점", "인증번호")
        val cut = bad.indexOf("인증번호") + 1
        assertNull(prepare(config, parts(bad.take(cut)) + parts(bad.drop(cut))))
    }

    @Test fun duplicateUsesStableKeyAcrossRestartButSeparateTransactionsCanPass() {
        val first = requireNotNull(prepare(config, parts(sample)))
        val stored = mapOf(first.key to 3000L)
        val restartedConfig = config.copy()
        val repeated = requireNotNull(prepare(restartedConfig, parts(sample)))
        assertTrue(seenRecently(stored[repeated.key], 4500))
        val newSms = requireNotNull(prepare(restartedConfig, parts(sample, timestamp = 1100)))
        assertFalse(seenRecently(stored[newSms.key], 4500))
        assertFalse(seenRecently(stored[first.key], 8L * 24 * 60 * 60 * 1000))
    }

    @Test fun disabledOrInvalidConfigurationNeverForwards() {
        assertFalse(Config().enabled)
        assertNull(prepare(config.copy(enabled = false), parts(sample)))
        assertNull(prepare(config.copy(sim = -1), parts(sample)))
        assertNull(prepare(config.copy(recipient = config.sender), parts(sample)))
        assertNull(prepare(config.copy(recipient = "119"), parts(sample)))
    }

    @Test fun pushFromDesignatedCardAppIsForwardedWithoutOtp() {
        val app = config.copy(cardApp = "com.example.card")
        val body = "12,300원 일시불\n03/14 09:08\n봄빛 문구점"
        val push = requireNotNull(preparePush(app, "com.example.card", "삼성카드 승인", body))
        assertEquals("승인 12,300원\n봄빛 문구점\n03/14 09:08", push.text)
        assertEquals(push, preparePush(app, "com.example.card", "삼성카드 승인", body))
        // 제목이 일반 안내여도 본문에 모든 필드가 있으면 전달한다.
        assertEquals(push.text, preparePush(app, "com.example.card", "결제 알림", "승인 $body")?.text)
        assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08",
            preparePush(app, "com.example.card", "승인취소", body)?.text)
        assertNull(preparePush(app.copy(cancellations = false), "com.example.card", "승인취소", body))
        assertNull(preparePush(app, "com.example.other", "삼성카드 승인", body))
        assertNull(preparePush(config, "com.example.card", "삼성카드 승인", body))
        assertNull(preparePush(app.copy(enabled = false), "com.example.card", "삼성카드 승인", body))
        assertNull(preparePush(app, "com.example.card", "인증번호 안내", "승인 $body"))
        assertNull(preparePush(app, "com.example.card", "OTP", "승인 $body"))
        assertNull(preparePush(app, "com.example.card", "삼성카드 승인", "$body\n인증번호 123456"))
        assertFalse(config.copy(cardApp = "not a package").valid())
    }

    @Test fun smsAndPushOfSameTransactionBlockEachOtherOnly() {
        val app = config.copy(cardApp = "com.example.card")
        val sms = requireNotNull(prepare(app, parts(sample)))
        // 가맹점 표기가 달라도 상태·금액·시각이 같으면 같은 거래다.
        val push = requireNotNull(preparePush(app, "com.example.card", "삼성카드 승인", "12,300원\n03/14 09:08\n봄빛문구점"))
        assertEquals(sms.event, push.otherEvent)
        assertEquals(push.event, sms.otherEvent)
        // 같은 경로의 별도 거래는 서로 막지 않는다.
        val secondSms = requireNotNull(prepare(app, parts(sample, timestamp = 1100)))
        assertNotEquals(sms.key, secondSms.key)
        assertNotEquals(sms.event, secondSms.otherEvent)
        for (other in listOf(
            preparePush(app, "com.example.card", "삼성카드 승인", "12,400원\n03/14 09:08\n봄빛 문구점"),
            preparePush(app, "com.example.card", "삼성카드 승인", "12,300원\n03/14 09:09\n봄빛 문구점"),
            preparePush(app, "com.example.card", "삼성카드 승인취소", "12,300원\n03/14 09:08\n봄빛 문구점"),
        )) assertNotEquals(sms.event, requireNotNull(other).otherEvent)
    }
}
