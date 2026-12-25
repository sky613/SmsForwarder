# 카드 알림 전달

본인 휴대폰에 새로 도착한 원화 카드 결제 SMS·텍스트 MMS와 삼성 메시지 알림에서 승인·취소, 금액, 가맹점, 거래 일시와 누적 사용액을 추출해 확인한 전화번호로 보낸다. 설치 직후에는 꺼져 있다. 지원 범위는 SMS를 송수신할 수 있는 Android 8.0(API 26) 이상 기기다.

## 빌드와 설치

1. Android Studio에서 이 디렉터리를 연다. JDK 17 이상과 SDK Manager의 Android SDK Platform 37.2, Build Tools 37.0.0, Platform Tools가 필요하다. CLI에서는 Android SDK 위치를 `ANDROID_HOME` 또는 로컬 `local.properties`의 `sdk.dir`로 지정한다.
2. 프로젝트 루트에서 다음을 실행한다. 최초 빌드에는 Gradle 및 Android 의존성 다운로드가 필요하다.

   ```sh
   ./gradlew assembleDebug
   ```

   동일한 작업을 하는 스크립트는 `./scripts/build-apk.sh`이다. Windows에서는 `gradlew.bat assembleDebug`를 사용한다. APK 경로는 `app/build/outputs/apk/debug/app-debug.apk`이다.

3. 개인 휴대폰의 개발자 옵션에서 USB 디버깅을 허용하고 연결한 컴퓨터를 확인한다. Android Studio의 Run을 사용하거나 아래 명령으로 설치한다.

   ```sh
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

4. 휴대폰에서 **카드 알림 전달**을 처음 열면 필요한 권한을 자동으로 요청한다. Android 권한 창에서 선택한다. 화면 위쪽의 전달 경로(카드사 문자·앱 → 이 휴대폰의 SIM → 받는 번호)에서 권한이 꺼진 구간은 빨간색과 안내 문구로 표시된다. 미허용 권한이 있으면 화면 하단에 **권한 허용**과 **앱 권한 설정**이 표시된다. **권한 허용**을 눌러도 Android 권한 창이 뜨지 않으면 **앱 권한 설정**에서 확인한다.
5. 전달받을 번호와 카드사 발신번호를 직접 입력한다. 카드사 번호는 본인 단말에서 확인한 결제 알림의 발신번호를 최대 2개 등록할 수 있다. 하나만 등록하려면 두 번째 칸을 비워 둔다. 수신 대상은 국내 휴대폰 번호 또는 국제 형식(+국가번호)을 사용한다.
6. 발송할 SIM과 승인·취소 조건을 선택하고 **설정 저장**에서 입력한 번호를 확인한다.
7. MMS도 전달하려면 **MMS 권한 허용**에서 문자 읽기 권한을 허용한다. 기본 메시지 앱이 MMS 다운로드를 완료해야 한다. 일반 SMS 전달은 이 권한 없이도 사용할 수 있다.
8. 갤럭시 채팅+도 전달하려면 앱의 **삼성 메시지 알림 접근 설정**에서 **카드 알림 전달 — 삼성 메시지**의 접근을 허용한다.
9. 상단 **자동 전달**을 켜고 수신번호·발신번호·회선·전달 조건을 최종 확인한다. 끄기는 즉시 저장된다. 번호 또는 회선을 바꾸려면 먼저 끈다. 이미 통신사에 제출한 SMS는 취소할 수 없다.

## 내 번호로 수신·전달 테스트

자동 전달을 끄고 테스트 요약을 받을 전화번호를 저장한 뒤 발송 SIM을 고른다. **내 번호로 수신·전달 테스트**를 눌러 열린 창의 **내 휴대전화 번호**에 번호를 직접 입력하고 **요약을 받을 번호**가 맞는지 확인한다. **메시지 앱 열기**를 누르고, 준비된 내용을 수정하지 않고 같은 SIM의 일반 SMS로 보낸다.

선택한 번호에서 보낸 샘플을 5분 안에 실제로 수신하면, 앱이 설정에 저장한 받는 전화번호로 `[테스트]` 결제 요약을 한 번만 전달한다. **최근 발송 → 마지막 테스트**에서 결과를 확인할 수 있다. 테스트 대기는 직접 취소하거나 전달 설정을 저장하면 종료된다. 실제 SMS 2건에 요금이 발생할 수 있다. 통신사가 자기 번호로 보내는 SMS를 수신시키지 않거나 메시지 앱이 RCS/MMS로 보내면 테스트 응답이 오지 않는다.

## 전달되는 내용

아래는 파서가 지원하는 합성 예시다. 실제 고객 문자를 포함하지 않는다.

| 새로 수신한 SMS | 전달받는 SMS |
| --- | --- |
| [Web발신]<br>삼성1234승인<br>김*수님<br>12,300원 일시불<br>03/14 09:08<br>봄빛 문구점<br>누적 240,800원 | 승인 12,300원<br>봄빛 문구점<br>03/14 09:08<br>누적 240,800원 |
| 삼성카드 승인취소<br>12,300원<br>03/14 10:15<br>봄빛 문구점 | 취소 12,300원<br>봄빛 문구점<br>03/14 10:15 |
| [삼성카드]<br>가맹점: 봄빛 문구점<br>거래 일시: 03/14 09:08<br>결제 금액: 12,300원<br>상태: 승인 | 승인 12,300원<br>봄빛 문구점<br>03/14 09:08 |
| [KB국민카드] 승인<br>12,300원<br>03/14 09:08<br>봄빛 문구점 | 승인 12,300원<br>봄빛 문구점<br>03/14 09:08 |

등록한 발신번호의 SMS에서 거래 상태(승인·취소·승인취소), 양의 원화 결제 금액, 거래 일시, 가맹점이 각각 하나씩 확인되면 카드사 이름이나 필드 순서와 관계없이 전달한다. 카드사 표기는 생략할 수 있다. 줄바꿈·공백·세로줄·세미콜론으로 구분된 항목을 처리하며, 가맹점·이용처·매장명, 결제금액·이용금액, 거래일시·승인일시 같은 표기를 인식한다. 날짜는 월/일, 연-월-일, 한국어 연·월·일 표기와 시:분을 지원한다. 금액은 원·KRW·₩ 표기를 처리한다. 취소 금액 앞의 마이너스 표기는 취소 상태로 표현한다. **누적 사용액 포함**이 체크되어 있고 누적 사용액이 하나 확인되면 결제 요약 끝에 표시한다. 기존 설정은 기본값인 체크 상태로 적용된다. 마스킹된 이름, 일시불·할부, 잔여 한도는 전달 내용에서 빠진다. 가맹점은 허용 문자로 구성된 최대 24자다. 필수 항목의 값이 중복되거나 가맹점을 특정할 수 없는 문자는 제외한다.

입력은 Android가 같은 SMS로 묶어 전달한 PDU만 순서대로 결합한다. 한 조각이라도 발신번호가 다르면 제외한다. 국내 번호의 공백·괄호·하이픈과 +82 표기를 정규화한 후 전체 번호가 일치해야 한다. 메시지 전체에서 인증·로그인·발급 관련 문구를 확인하며 결제 필드만으로 새 SMS를 만든다. 외화 금액, 임의의 안내 문구, 미지원 양식, 첨부파일이 있는 MMS, 카드사 앱 푸시 알림은 처리 대상에서 제외한다. 새 양식을 지원할 때에는 개인 식별 정보를 제거한 합성 예시로 파서와 단위 테스트를 함께 갱신한다.

### 텍스트 MMS

기본 메시지 앱이 MMS를 다운로드해 받은 메시지함에 넣으면 Android 백그라운드 작업에서 확인한다. 권한을 허용하고 자동 전달이 켜진 이후에 도착한 최근 24시간 이내 MMS만 확인한다. 등록한 발신번호와 일치하는 메시지에서만 제목과 텍스트 본문을 읽으며, 사진·파일은 열지 않는다. 인증·OTP 관련 제목이나 본문은 제외한다. 원본 MMS를 다시 보내는 대신 결제 요약을 일반 SMS로 전달한다. 기기가 절전 상태이면 처리가 지연될 수 있다. [Android 백그라운드 작업](https://developer.android.com/topic/performance/background-optimization#trigger-jobs-content)

### 삼성 메시지 채팅+ (RCS)

Android 11 이상에서 별도로 알림 접근을 허용하면, 시스템에 설치된 삼성 메시지가 새로 올린 알림 중 한 사람의 최신 텍스트 메시지를 확인한다. 발신자 메타데이터의 `tel:` 번호가 등록한 카드사 번호와 일치하고 제목과 본문에 인증·OTP 관련 문구가 없을 때만 기존 결제 필터에 넘긴다. 발신자 번호나 전체 본문을 알림이 제공하지 않으면 전달하지 않는다. 삼성 메시지의 일반 SMS·MMS 알림도 같은 경로로 들어올 수 있으므로, 같은 발신번호에서 상태·결제 금액·가맹점·일시가 같은 거래가 두 경로로 2분 안에 들어오면 한 번만 발송한다. 알림 접근은 Android에서 기기의 알림을 제공하는 권한이며, 앱은 삼성 메시지 외 알림의 내용을 읽지 않는다. [Android 알림 서비스](https://developer.android.com/reference/android/service/notification/NotificationListenerService)

## 저장과 발송 상태

- 앱 전용 SharedPreferences에는 확인한 설정, 중복 식별용 SHA-256 값과 처리 시각, 최근 자동·테스트 발송 각각의 요청 ID·시각·상태를 보관한다. 자기 번호 테스트를 대기하는 동안에는 앱이 생성한 샘플, 발신·수신번호, SIM, 만료 시각을 저장한다. 수신 문자와 알림 원문, PDU는 앱 파일이나 로그에 쓰지 않는다. 문자 읽기 권한은 MMS에만 사용한다. 인터넷 권한, 서버, 광고·분석 SDK가 없다. 설정은 클라우드 백업과 기기 간 이전에서 제외한다. [Android 백업 규칙](https://developer.android.com/identity/data/autobackup)
- 동일 발신번호·동일 SMS 타임스탬프·동일 본문의 재수신은 7일 이내 최근 512건에서 차단한다. SMS 제출 전에 동기적으로 식별값을 기록한다. 기록 직후 프로세스가 종료되면 해당 건이 누락될 수 있으며, 이때 자동 재전송으로 중복을 만들지 않는다. 오래된 항목은 다음 처리 때 정리한다. 카드사가 새 타임스탬프로 보낸 별도 SMS는 새 거래 알림으로 취급한다.
- 선택한 활성 subscription ID만 사용한다. 듀얼 SIM에서 기본 발송 회선이 바뀌어도 선택은 유지되며, 선택한 SIM이 비활성화되면 해당 건은 실패로 표시한다. SIM 교체 후에는 회선을 다시 확인한다. [SubscriptionManager](https://developer.android.com/reference/android/telephony/SubscriptionManager)
- **발송 성공**은 Android가 보낸 SMS의 성공 콜백을 돌려준 시점이다. 상대방 수신은 수신 기기에서 확인한다. 5분 동안 콜백이 없으면 **결과 미확인**으로 표시하고, 이후 콜백이 도착하면 갱신한다. 앱 외부에서는 기본 메시지 앱의 보낸 문자함에 요약이 남을 수 있다. [SmsManager](https://developer.android.com/reference/android/telephony/SmsManager)

## 설치 방식과 Android 제한

| 환경 | 개인 단말에서 확인할 점 |
| --- | --- |
| Android 8~9 | SMS 수신·발송과 활성 SIM 조회는 런타임 권한이다. 권한이 거부되면 자동 전달을 켤 수 없다. [런타임 권한](https://source.android.com/docs/core/permissions/runtime_perms) |
| Android 10 이상 | RECEIVE_SMS, SEND_SMS와 MMS 처리에 쓰는 READ_SMS는 hard-restricted permission이다. 설치 관리자가 허용 목록에 포함해야 사용자가 권한을 부여할 수 있다. APK 파일을 눌러 설치하면 설치 관리자·제조사·관리 정책에 따라 SMS 권한을 허용할 수 없을 수 있다. [권한 정의](https://developer.android.com/reference/android/Manifest.permission#RECEIVE_SMS) · [제한된 권한](https://source.android.com/docs/core/permissions/runtime_perms) |
| Android Studio·ADB 설치 | AOSP의 일반 shell 설치는 기본적으로 제한 권한을 허용 목록에 넣는다. 실제 런타임 권한은 앱에서 요청한다. 회사 관리 기기 등에서 정책이 차단하면 해당 기기에서는 발송을 사용할 수 없다. [AOSP 설치 구현](https://android.googlesource.com/platform/frameworks/base/+/main/services/core/java/com/android/server/pm/PackageManagerShellCommand.java) |
| Google Play 설치·배포 | Play는 SMS 권한을 기본 핸들러와 승인된 예외 용도로 제한한다. 이 프로젝트는 개인 단말용 APK이며 Play 심사 승인을 전제로 하지 않는다. [Google Play SMS 권한 정책](https://support.google.com/googleplay/android-developer/answer/10208820) |
| 백그라운드 | Android 8 이상의 암시적 브로드캐스트 제한에서 SMS_RECEIVED는 예외다. 최근 앱 목록에서 화면을 닫거나 일반 프로세스가 종료되어도 Manifest receiver가 수신할 수 있다. 상시 서비스가 필요하지 않다. [브로드캐스트 예외](https://developer.android.com/develop/background-work/background-tasks/broadcasts/broadcast-exceptions) |
| 재부팅·강제 종료 | 재부팅 후 최초 잠금 해제 시 기존 설정에 접근할 수 있다. 그 이후 도착하는 새 SMS를 대상으로 한다. 강제 종료하면 앱을 다시 열어야 하며 Android 15 이상에서는 대기 중인 PendingIntent도 취소된다. 중지 기간의 문자를 소급 조회하지 않는다. [Direct Boot](https://developer.android.com/privacy-and-security/direct-boot) · [Android 15 중지 상태](https://developer.android.com/about/versions/15/behavior-changes-all#stopped-state) |
| 장기 미사용 | 앱 최대 절전이나 권한 자동 재설정으로 수신이 중단될 수 있다. 이전에 작동하던 앱이 멈추면 앱 정보에서 권한·미사용 앱 설정과 선택한 SIM의 활성 상태를 확인한다. [앱 최대 절전](https://developer.android.com/topic/performance/app-hibernation) |
| Android 17 | WebOTP 메시지는 OS가 일반 앱에 대한 전달을 지연하며, target 37에서는 일반 SMS에서 감지한 OTP도 보호한다. 앱은 지연 후 도착한 메시지에도 동일한 필터를 적용한다. [Android 17 전체 앱 동작 변경](https://developer.android.com/about/versions/17/behavior-changes-all#sms-otp-protection) · [target 37 동작 변경](https://developer.android.com/about/versions/17/behavior-changes-17#otp-protection) |

## 빌드 버전과 테스트

2026-12-22에 Google Maven의 안정 배포본과 공식 호환표를 확인했다. compile SDK 37.2, target SDK 37, min SDK 26, Build Tools 37.0.0, AGP 9.5.3, Gradle 9.6.0, Kotlin·Compose Compiler 2.4.21, Compose BOM 2026.12.00, Activity Compose 1.13.1을 고정했다. Material 3 버전은 BOM이 관리한다. [AGP 호환표](https://developer.android.com/build/releases/agp-9-5-0-release-notes) · [Compose BOM 버전표](https://developer.android.com/develop/ui/compose/bom/bom-mapping) · [Activity 릴리스](https://developer.android.com/jetpack/androidx/releases/activity)

아래 명령은 JVM에서 합성 문자와 모의 발송 함수로 단위 테스트를 실행한다. 실제 SMS는 전송되지 않는다.

```sh
./gradlew testDebugUnitTest
```

[실기기 테스트 체크리스트](docs/device-checklist.md)에는 승인·취소 실수신, 멀티파트, 듀얼 SIM, 전송 실패, 앱 종료 및 재부팅 후의 확인 절차와 예상 결과가 있다.
# SmsForwarder
# SmsForwarder
# SmsForwarder
