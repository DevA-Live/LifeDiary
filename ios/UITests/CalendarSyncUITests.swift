import XCTest

@MainActor
final class CalendarSyncUITests: XCTestCase {
    override func setUp() {
        super.setUp()
        continueAfterFailure = false
    }

    private func configure(_ origin: URL) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchEnvironment["LIFEDIARY_TEST_PROFILE"] = UUID().uuidString
        app.launch()
        let settings = app.tabBars.buttons["설정"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15))
        settings.tap()
        app.buttons["서버 설정 및 계정 연결"].tap()
        app.buttons["계정으로 사용"].tap()
        let address = app.textFields.firstMatch
        address.tap()
        address.typeText(origin.absoluteString)
        app.navigationBars.buttons["저장"].tap()
        XCTAssertTrue(app.buttons["로그인"].waitForExistence(timeout: 10))
        return app
    }

    private func credentials(_ user: IsolatedSyncServer.User, signup: Bool = false, app: XCUIApplication) {
        let address = app.textFields["이메일"]
        address.tap()
        address.typeText(user.email)
        let password = app.secureTextFields[signup ? "새 비밀번호 (15자 이상)" : "비밀번호"]
        password.tap()
        if signup { dismissPasswordPrompt(in: app, signup: true) }
        password.typeText(user.password)
        let submit = app.buttons[signup ? "회원가입" : "로그인"]
        XCTAssertTrue(submit.isEnabled)
        submit.tap()
    }

    private func signIn(_ user: IsolatedSyncServer.User, app: XCUIApplication) {
        credentials(user, app: app)
        dismissPasswordPrompt(in: app, signup: false)
        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 15))
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 15))
        app.buttons["일"].firstMatch.tap() // keep the day's rows visible on smaller screens
    }

    private func signOut(_ app: XCUIApplication) {
        app.tabBars.buttons["설정"].tap()
        app.buttons["로그아웃"].tap()
        XCTAssertTrue(app.buttons["로그인"].waitForExistence(timeout: 10))
    }

    private func closeNotice(_ app: XCUIApplication) {
        let ok = app.alerts.buttons["확인"]
        XCTAssertTrue(ok.waitForExistence(timeout: 8))
        ok.tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }

    private func add(_ title: String, app: XCUIApplication) {
        app.buttons["일정 추가"].tap()
        let field = app.textFields["event-title"]
        field.tap()
        field.typeText(title)
        app.buttons["event-save"].tap()
        XCTAssertTrue(app.staticTexts[title].waitForExistence(timeout: 8))
    }

    private func appendTitle(_ suffix: String, to title: String, app: XCUIApplication) {
        app.staticTexts[title].firstMatch.tap()
        app.buttons["수정"].tap()
        let field = app.textFields["event-title"]
        field.tap()
        field.typeText(suffix)
        app.buttons["event-save"].tap()
        XCTAssertTrue(app.navigationBars[title + suffix].waitForExistence(timeout: 8))
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }

    private func title(_ row: [String: Any]) -> String? {
        (row["payload"] as? [String: Any])?["title"] as? String
    }

    func testSignupCalendarCRUDAndAccountIsolation() async throws {
        let qa = try await IsolatedSyncServer()
        let a = IsolatedSyncServer.User()
        let b = IsolatedSyncServer.User()
        let app = configure(qa.origin)

        app.buttons["회원가입"].tap()
        credentials(a, signup: true, app: app)
        closeNotice(app)
        let token = try await qa.verifyToken(a)
        app.buttons["이메일 인증"].tap()
        let tokenField = app.secureTextFields["이메일에서 받은 토큰"]
        tokenField.tap()
        tokenField.typeText(token)
        app.buttons["이메일 인증"].tap()
        closeNotice(app)
        let aToken = try await qa.login(a)
        let dayFormat = DateFormatter()
        dayFormat.locale = Locale(identifier: "en_US_POSIX")
        dayFormat.dateFormat = "yyyy-MM-dd"
        let legacyName = "Existing numeric schedule"
        let legacy = try await qa.request("/api/v2/schedules", body: [
            "date": dayFormat.string(from: .now), "title": legacyName, "category": "OTHER", "status": "UPCOMING"
        ], bearer: aToken)
        XCTAssertNotNil(legacy["id"] as? NSNumber)
        signIn(a, app: app)
        XCTAssertTrue(app.staticTexts[legacyName].waitForExistence(timeout: 7))
        let name = "Calendar QA"
        add(name, app: app)
        XCTAssertTrue(app.staticTexts[legacyName].exists)
        let created = try await qa.waitForRow(aToken) { self.title($0) == name }
        let id = try XCTUnwrap(created["id"] as? String)
        XCTAssertNotNil(UUID(uuidString: id))
        XCTAssertEqual(created["revision"] as? String, "1")
        let payload = try XCTUnwrap(created["payload"] as? [String: Any])
        XCTAssertEqual(payload["timeType"] as? String, "TIMED")

        appendTitle(" edited", to: name, app: app)
        let edited = try await qa.waitForRow(aToken) { self.title($0) == name + " edited" }
        XCTAssertEqual(edited["id"] as? String, id)
        XCTAssertEqual(edited["revision"] as? String, "2")
        signOut(app)
        try await qa.register(b)
        signIn(b, app: app)
        XCTAssertFalse(app.staticTexts[legacyName].exists)
        XCTAssertFalse(app.staticTexts[name + " edited"].exists)
        let bToken = try await qa.login(b)
        let bRows = try await qa.rows(bToken)
        XCTAssertTrue(bRows.isEmpty)
        signOut(app)

        signIn(a, app: app)
        app.staticTexts[name + " edited"].tap()
        app.buttons["삭제"].tap()
        app.buttons["삭제"].firstMatch.tap()
        let deleted = try await qa.waitForRow(aToken) { $0["id"] as? String == id && $0["deleted"] as? Bool == true }
        XCTAssertEqual(deleted["revision"] as? String, "3")
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.staticTexts[name + " edited"].exists)
    }

    func testOfflineReconnectConflictAndRemoteDeletion() async throws {
        let qa = try await IsolatedSyncServer()
        let relay = try LoopbackRelay(upstreamPort: XCTUnwrap(qa.origin.port))
        let relayURL = try await relay.start()
        defer { relay.stop() }
        let user = IsolatedSyncServer.User()
        try await qa.register(user)
        let peer = try await qa.login(user)
        let app = configure(relayURL)
        signIn(user, app: app)
        relay.setOnline(false)
        add("Offline event", app: app)
        let beforeReconnect = try await qa.rows(peer)
        XCTAssertTrue(beforeReconnect.isEmpty)
        app.tabBars.buttons["동기화"].tap()
        XCTAssertTrue(app.staticTexts["미전송 1개"].waitForExistence(timeout: 8))
        relay.setOnline(true)
        // The interface stays up when a server restarts. Foreground the app to trigger a new pull.
        XCUIDevice.shared.press(.home)
        app.activate()
        let created = try await qa.waitForRow(peer) { self.title($0) == "Offline event" }
        XCTAssertTrue(app.staticTexts["미전송 0개"].waitForExistence(timeout: 8))
        app.tabBars.buttons["캘린더"].tap()

        // The other client modifies the original revision while this device has an unsent edit.
        relay.setOnline(false)
        appendTitle(" local", to: "Offline event", app: app)
        let updated = try await qa.change(created, title: "Peer edit", token: peer)
        relay.setOnline(true)
        app.tabBars.buttons["동기화"].tap()
        app.buttons["동기화 / 새로고침"].tap()
        let resolve = app.buttons["충돌 해결"]
        XCTAssertTrue(resolve.waitForExistence(timeout: 10))
        resolve.tap()
        app.buttons["내 변경 다시 적용"].tap()
        let applied = try await qa.waitForRow(peer) { self.title($0) == "Offline event local" }
        XCTAssertNotEqual(applied["revision"] as? String, updated["revision"] as? String)
        XCTAssertTrue(app.staticTexts["미전송 0개"].waitForExistence(timeout: 8))
        app.tabBars.buttons["캘린더"].tap()

        relay.setOnline(false)
        appendTitle(" again", to: "Offline event local", app: app)
        let tombstone = try await qa.change(applied, title: nil, token: peer)
        relay.setOnline(true)
        app.tabBars.buttons["동기화"].tap()
        app.buttons["동기화 / 새로고침"].tap()
        XCTAssertTrue(resolve.waitForExistence(timeout: 10))
        resolve.tap()
        let retry = app.buttons["내 변경 다시 적용"]
        XCTAssertFalse(retry.exists && retry.isEnabled)
        app.buttons["서버 버전 사용 (내 변경 버림)"].tap()
        XCTAssertTrue(app.staticTexts["미전송 0개"].waitForExistence(timeout: 8))
        app.tabBars.buttons["캘린더"].tap()
        XCTAssertFalse(app.staticTexts["Offline event local again"].exists)
        let finalRows = try await qa.rows(peer)
        XCTAssertEqual(finalRows.count, 1)
        XCTAssertEqual(finalRows.first?["deleted"] as? Bool, true)
        XCTAssertEqual(finalRows.first?["revision"] as? String, tombstone["revision"] as? String)
    }
}
