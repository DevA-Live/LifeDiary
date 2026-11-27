import XCTest

@MainActor
final class LifeDiaryUITests: XCTestCase {
    func testOfflineCalendarConflictReviewAndPersistence() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchEnvironment["LIFEDIARY_TEST_PROFILE"] = UUID().uuidString
        app.launch()

        let add = app.buttons["일정 추가"]
        XCTAssertTrue(add.waitForExistence(timeout: 15))
        createEvent("First event", app: app)
        createEvent("Overlapping event", app: app, expectConflict: true)

        let event = app.staticTexts["First event"]
        XCTAssertTrue(event.waitForExistence(timeout: 5))
        event.tap()
        app.buttons["일정 후기 추가 / 수정"].tap()
        let mood = app.buttons["좋음"]
        XCTAssertTrue(mood.waitForExistence(timeout: 5))
        mood.tap()
        let memo = app.textViews["review-memo"]
        memo.tap()
        memo.typeText("Quick memo survives")
        app.buttons["저장"].firstMatch.tap()
        XCTAssertTrue(app.buttons["수정"].waitForExistence(timeout: 5))

        app.terminate()
        app.launch()
        XCTAssertTrue(event.waitForExistence(timeout: 10))
        event.tap()
        app.buttons["일정 후기 추가 / 수정"].tap()
        XCTAssertTrue(memo.waitForExistence(timeout: 5))
        XCTAssertEqual(memo.value as? String, "Quick memo survives")
        XCTAssertTrue(mood.isSelected)
    }

    func testDateOnlyDiaryRecallAndAccountServerValidation() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchEnvironment["LIFEDIARY_TEST_PROFILE"] = UUID().uuidString
        app.launch()

        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 15))
        app.buttons["일정 추가"].tap()
        setToggle("시간 지정", to: false, app: app)
        let title = app.textFields["event-title"]
        title.tap()
        title.typeText("Date only")
        app.buttons["event-save"].tap()
        XCTAssertTrue(app.staticTexts["시간 미지정"].waitForExistence(timeout: 5))

        app.tabBars.buttons["일기"].tap()
        app.buttons["선택한 날짜의 일기"].tap()
        let diaryTitle = app.textFields["diary-title"]
        XCTAssertTrue(diaryTitle.waitForExistence(timeout: 5))
        diaryTitle.tap()
        diaryTitle.typeText("Recall record")
        let body = app.textViews["diary-body"]
        body.tap()
        body.typeText("A diary written offline.")
        app.navigationBars.buttons["저장"].tap()
        XCTAssertTrue(app.staticTexts["Recall record"].waitForExistence(timeout: 5))
        app.staticTexts["Recall record"].tap()
        XCTAssertTrue(app.staticTexts["A diary written offline."].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Date only"].exists)

        app.tabBars.buttons["설정"].tap()
        app.buttons["서버 설정 및 계정 연결"].tap()
        let accountMode = app.buttons["계정으로 사용"]
        accountMode.tap()
        XCTAssertTrue(accountMode.isSelected)
        let server = app.textFields.firstMatch
        server.tap()
        server.typeText("http://localhost:8080")
        app.navigationBars.buttons["저장"].tap()
        let rejection = app.staticTexts["계정 서버의 HTTPS 주소를 입력하세요."]
        XCTAssertTrue(rejection.waitForExistence(timeout: 5))
    }

    func testUnavailableAIPreservesInput() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchEnvironment["LIFEDIARY_TEST_PROFILE"] = UUID().uuidString
        app.launch()
        let menu = app.buttons["calendar-menu"]
        XCTAssertTrue(menu.waitForExistence(timeout: 12))
        app.tabBars.buttons["설정"].tap()
        app.buttons["서버 설정 및 계정 연결"].tap()
        let server = app.textFields.firstMatch
        server.tap()
        server.typeText("http://127.0.0.1:1")
        app.navigationBars.buttons["저장"].tap()
        app.tabBars.buttons["캘린더"].tap()
        menu.tap()
        app.buttons["선택한 날짜로 AI 대화"].tap()
        let input = app.descendants(matching: .any).matching(identifier: "chat-message").firstMatch
        XCTAssertTrue(input.waitForExistence(timeout: 7))
        input.tap()
        input.typeText("Keep this unsent message")
        app.buttons["전송"].tap()
        let error = "Life Diary 서버에 연결할 수 없습니다. 주소와 서버 실행 상태를 확인하세요."
        XCTAssertTrue(app.staticTexts[error].waitForExistence(timeout: 6))
        if app.alerts.firstMatch.exists { app.alerts.firstMatch.buttons["확인"].tap() }
        XCTAssertTrue((input.value as? String)?.contains("Keep this unsent message") == true)
        XCTAssertFalse(app.buttons["AI 일기 초안"].isEnabled)
    }

    private func setToggle(_ title: String, to enabled: Bool, app: XCUIApplication) {
        let toggle = app.switches[title]
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        let expected = enabled ? "1" : "0"
        if (toggle.value as? String) != expected {
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.91, dy: 0.5)).tap()
        }
        XCTAssertEqual(toggle.value as? String, expected)
    }

    private func createEvent(_ value: String, app: XCUIApplication, expectConflict: Bool = false) {
        app.buttons["일정 추가"].tap()
        let title = app.textFields["event-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        title.tap()
        title.typeText(value)
        app.buttons["event-save"].tap()
        if expectConflict {
            let accept = app.alerts.buttons["그대로 저장"]
            XCTAssertTrue(accept.waitForExistence(timeout: 5))
            accept.tap()
        }
        XCTAssertTrue(app.staticTexts[value].waitForExistence(timeout: 5))
    }
}

extension LifeDiaryUITests {
    func testLiveAccountRoundTrip() throws {
        let env = ProcessInfo.processInfo.environment
        guard let origin = env["LIFEDIARY_QA_ORIGIN"], let email = env["LIFEDIARY_QA_EMAIL"],
              let password = env["LIFEDIARY_QA_PASSWORD"] else {
            throw XCTSkip("Requires a verified synthetic account on an isolated, trusted HTTPS V2 server.")
        }
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchEnvironment["LIFEDIARY_TEST_PROFILE"] = UUID().uuidString
        app.launch()
        XCTAssertTrue(app.tabBars.buttons["설정"].waitForExistence(timeout: 12))
        app.tabBars.buttons["설정"].tap()
        app.buttons["서버 설정 및 계정 연결"].tap()
        let accountMode = app.buttons["계정으로 사용"]
        accountMode.tap()
        XCTAssertTrue(accountMode.isSelected)
        let server = app.textFields.firstMatch
        server.tap()
        server.typeText(origin)
        app.navigationBars.buttons["저장"].tap()

        func signIn() {
            let address = app.textFields["이메일"]
            XCTAssertTrue(address.waitForExistence(timeout: 7))
            address.tap()
            address.typeText(email)
            let secret = app.secureTextFields["비밀번호"]
            secret.tap()
            secret.typeText(password)
            app.buttons["로그인"].tap()
            XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 20))
        }
        signIn()
        let title = "Account round trip " + UUID().uuidString.prefix(8)
        createEvent(String(title), app: app)
        app.terminate()
        app.launch()
        XCTAssertTrue(app.staticTexts[String(title)].waitForExistence(timeout: 18))

        app.tabBars.buttons["설정"].tap()
        app.buttons["로그아웃"].tap()
        let device = app.buttons["이 기기의 기록 열기"]
        XCTAssertTrue(device.waitForExistence(timeout: 12))
        device.tap()
        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 8))
        XCTAssertFalse(app.staticTexts[String(title)].exists)
    }
}

extension LifeDiaryUITests {
    func testEndNotificationOpensReview() throws {
        let env = ProcessInfo.processInfo.environment
        guard let profile = env["LIFEDIARY_QA_NOTIFICATION_PROFILE"] else {
            throw XCTSkip("Requires a synthetic profile with one ended event awaiting notification.")
        }
        continueAfterFailure = false
        let app = XCUIApplication()
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        app.launchEnvironment["LIFEDIARY_TEST_PROFILE"] = profile
        app.launch()

        let settings = app.tabBars.buttons["설정"]
        XCTAssertTrue(settings.waitForExistence(timeout: 12))
        settings.tap()
        app.buttons["알림 표시 허용"].tap()
        let allow = springboard.buttons.matching(NSPredicate(format: "label == %@ OR label == %@", "Allow", "허용")).firstMatch
        if allow.waitForExistence(timeout: 4) { allow.tap() }

        let banner = springboard.staticTexts["QA ended schedule"]
        if !banner.waitForExistence(timeout: 6) {
            let top = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.01))
            top.press(forDuration: 0.1, thenDragTo: springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.7)))
        }
        XCTAssertTrue(banner.waitForExistence(timeout: 8))
        banner.tap()

        let mood = app.buttons["좋음"]
        if !mood.waitForExistence(timeout: 4) {
            let open = springboard.buttons.matching(NSPredicate(format: "label == %@ OR label == %@", "Open", "열기")).firstMatch
            if open.exists { open.tap() }
            else if banner.exists { banner.tap() }
        }
        XCTAssertTrue(mood.waitForExistence(timeout: 10))
        mood.tap()
        let memo = app.textViews["review-memo"]
        memo.tap()
        memo.typeText("Recorded from the end alert")
        app.buttons["저장"].firstMatch.tap()
        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 8))
    }
}
