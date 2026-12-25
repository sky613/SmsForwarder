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
        assertEquals("승인 12,300원\n봄빛 문구점\n03/14 09:08\n누적 240,800원", prepare(config, parts(sample))?.text)
    }

    @Test fun cumulativeIsOptionalAndDoesNotChangeCrossSourceIdentity() {
        val base = sample.replace("누적 240,800원\n", "")
        val expected = "승인 12,300원\n봄빛 문구점\n03/14 09:08"
        val plain = requireNotNull(prepare(config, parts(base)))
        assertEquals(expected, plain.text)
        assertEquals(plain.transaction, prepare(config, parts(sample))?.transaction)
        val excluded = requireNotNull(prepare(config.copy(includeCumulative = false), parts(sample)))
        assertEquals(expected, excluded.text)
        assertEquals(plain.transaction, excluded.transaction)
        assertEquals("$expected\n누적 0원", prepare(config, parts("$base\n누적 사용액: 0원"))?.text)
        assertEquals(expected, prepare(config, parts("$sample\n누적 500원"))?.text)
    }

    @Test fun cumulativeFitsOneUnicodeSmsWithoutLosingAmounts() {
        val merchant = "가".repeat(24)
        val body = "승인 999,999,999원 2028-03-14 09:08 $merchant\n누적 888,888,888원"
        val text = requireNotNull(prepare(config, parts(body))).text
        assertEquals("승인 999999999원\n$merchant\n2028/03/14 09:08\n누적 888888888원", text)
        assertTrue(text.length <= 70)
    }

    @Test fun downloadedMmsUsesPaymentAndSenderFiltersAndStableMessageIdentity() {
        val message = parts(sample).single()
        val mms = requireNotNull(prepareMms(config, 10, message, "알림"))
        assertEquals(prepare(config, listOf(message))?.text, mms.text)
        assertEquals(mms, prepareMms(config, 10, message, "알림"))
        assertNotEquals(mms.key, prepareMms(config, 11, message, "알림")?.key)
        assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08\n누적 240,800원",
            prepareMms(config, 12, message.copy(body = sample.replace("승인", "취소")), "알림")?.text)
        assertNull(prepareMms(config.copy(enabled = false), 10, message, "알림"))
        assertNull(prepareMms(config, 10, message.copy(origin = "15990000"), "알림"))
        assertNull(prepareMms(config, 10, message.copy(body = "$sample\nOTP 123456"), "알림"))
        val encoded = "인증번호".toByteArray(Charsets.UTF_8).toString(Charsets.ISO_8859_1)
        val subject = requireNotNull(decodeMmsSubject(encoded, 106))
        assertEquals("인증번호", subject)
        assertNull(prepareMms(config, 10, message, subject))
    }

    @Test fun samsungNotificationRequiresRegisteredTelephoneUriAndFreshPaymentText() {
        val now = 200_000L
        val uri = "tel:+82 1588-0000"
        val result = requireNotNull(prepareSamsungNotification(config, uri, now, sample, now))
        assertTrue(result.fromNotification)
        assertEquals(result, prepareSamsungNotification(config, uri, now, sample, now))
        val sms = requireNotNull(prepare(config, parts(sample, timestamp = now)))
        assertEquals(sms.text, result.text)
        assertEquals(sms.transaction, result.transaction)
        assertNotEquals(sms.key, result.key)
        val cancellation = sample.replace("승인", "취소")
        assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08\n누적 240,800원",
            prepareSamsungNotification(config, uri, now, cancellation, now)?.text)
        assertNull(prepareSamsungNotification(config, null, now, sample, now))
        assertNull(prepareSamsungNotification(config, "1588-0000", now, sample, now))
        assertNull(prepareSamsungNotification(config, "tel:1599-0000", now, sample, now))
        assertNull(prepareSamsungNotification(config, uri, now - NOTIFICATION_WINDOW - 1, sample, now))
        assertNull(prepareSamsungNotification(config, uri, now, "$sample\nO T P 123456", now))
        assertNull(prepareSamsungNotification(config.copy(enabled = false), uri, now, sample, now))
    }

    @Test fun acceptsShinhanAmountAndDateJoinedByParenthesizedInstallment() {
        val body = "신한카드(1234)승인 김*수\n12,300원(일시불)03/14 09:08 봄빛 문구점\n누적240,800원"
        val expected = "승인 12,300원\n봄빛 문구점\n03/14 09:08\n누적 240,800원"
        assertEquals(expected, prepare(config, parts("[Web발신]\n$body"))?.text)
        assertEquals(expected, prepare(config, parts("[Web발신]\n알림\n\n$body".replace("일시불", "3개월")))?.text)
        assertNull(prepare(config, parts(body.replace("일시불", "인증번호"))))
        assertNull(prepare(config, parts(body, "15990000")))
    }

    @Test fun acceptsCommonFieldLabelsSeparatorsAndDateStyles() {
        val compact = "[테스트카드]|이용처: 봄빛 문구점;승인금액: ₩12,300|거래일시: 2028-02-29 9:08|처리상태: 승인"
        val korean = "매장명: 봄빛 문구점\n결제금액: KRW -12,300\n취소일시: 3월 14일 9:08\n결제취소"
        assertEquals("승인 12,300원\n봄빛 문구점\n2028/02/29 09:08", prepare(config, parts(compact))?.text)
        assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08", prepare(config, parts(korean))?.text)
        assertNull(prepare(config, parts(compact.replace("2028", "2027"))))
        assertNull(prepare(config, parts(compact.replace("₩", "USD "))))
        assertNull(prepare(config, parts("$compact|이용금액: 1,000원")))
        assertNull(prepare(config, parts("$compact|OTP: 123456")))
        assertNull(prepare(config, parts(compact.replace("|처리상태: 승인", ""))))
    }

    @Test fun selfTestOnlyAcceptsItsExactSampleFromTheTestSenderBeforeExpiry() {
        val now = 1000L
        val body = "${SELF_TEST_PREFIX}승인 100원 01/01 00:00 샘플ABCDEFGHIJ"
        val test = SelfTest(config.recipient, "01000000001", config.sim, body, now + SELF_TEST_DURATION)
        val input = parts(body, "+82 10-0000-0000")
        val reply = "[테스트] 승인 100원\n샘플ABCDEFGHIJ\n01/01 00:00"
        assertEquals(reply, test.reply(input, now))
        assertTrue(reply.length <= 70) // 한글 SMS 1건 한도
        assertNull(test.reply(parts(body), now))
        assertNull(test.reply(parts(body, test.recipient), now))
        assertNull(test.reply(parts(body.replace("100원", "200원"), test.sender), now))
        assertNull(test.reply(parts(reply, test.sender), now))
        assertNull(test.reply(input, test.expiresAt))
        assertNull(prepare(config, parts(body)))
        assertFalse(config.copy(sender = config.recipient).valid())
    }

    @Test fun overseasWonApprovalAndNegativeCancellationAreForwarded() {
        val overseas = "[Web발신]\n삼성1234해외승인 김*수\nKRW 45,600\n03/15 11:20 EXAMPLE*"
        val cancellation = "[Web발신]\n[삼성카드]\n삼성1234취소 김*수\n-12,300원 일시불\n03/14 09:08 봄빛 문구점"
        assertEquals("승인 45,600원\nEXAMPLE*\n03/15 11:20", prepare(config, parts(overseas))?.text)
        assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08", prepare(config, parts(cancellation))?.text)
        assertNull(prepare(config, parts(cancellation.replace("취소", "승인"))))
        assertNull(prepare(config, parts(overseas.replace("KRW", "USD"))))
        assertNull(prepare(config, parts("$overseas\n해외 결제 안내")))
        assertNull(prepare(config, parts("$overseas\n인증번호 123456")))
    }

    @Test fun cancellationAndTypePreferences() {
        for (kind in listOf("취소", "승인취소")) {
            val sms = parts(sample.replace("승인", kind))
            assertEquals("취소 12,300원\n봄빛 문구점\n03/14 09:08\n누적 240,800원", prepare(config, sms)?.text)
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
        assertEquals("승인 12,300원\n봄빛 문구점\n03/14 09:08\n누적 240,800원", prepare(config, parts(approval))?.text)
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
}
