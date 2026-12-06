import XCTest

@MainActor
final class ReplayUITests: XCTestCase {
    /// seed-replay.py commits a CREATE to H2 and leaves the same operation pending on disk.
    func testCommittedCreateIsAcknowledgedOnce() async throws {
        continueAfterFailure = false
        guard let raw = ProcessInfo.processInfo.environment["LIFEDIARY_QA_REPLAY"] else {
            throw XCTSkip("Requires a pre-acknowledgement outbox from seed-replay.py.")
        }

        let fixture = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any])
        let profile = try XCTUnwrap(fixture["profile"] as? String)
        let email = try XCTUnwrap(fixture["email"] as? String)
        let password = try XCTUnwrap(fixture["password"] as? String)
        let operationID = try XCTUnwrap(fixture["operationID"] as? String)
        let original = try XCTUnwrap(fixture["receipt"] as? [String: Any])
        let record = try XCTUnwrap(original["record"] as? [String: Any])
        XCTAssertNotNil(UUID(uuidString: profile))
        XCTAssertNotNil(UUID(uuidString: operationID))
        XCTAssertTrue(email.hasSuffix("@example.test"))
        XCTAssertEqual(record["revision"] as? String, "1")
        let qa = try await IsolatedSyncServer()
        XCTAssertEqual(qa.origin.absoluteString, fixture["origin"] as? String)

        let app = XCUIApplication()
        app.launchEnvironment["LIFEDIARY_TEST_PROFILE"] = profile
        app.launch()
        let settings = app.tabBars.buttons["설정"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15))
        settings.tap()
        app.buttons["서버 설정 및 계정 연결"].tap()
        app.buttons["계정으로 사용"].tap()
        let server = app.textFields.firstMatch
        server.tap()
        server.typeText(qa.origin.absoluteString)
        app.navigationBars.buttons["저장"].tap()

        let address = app.textFields["이메일"]
        XCTAssertTrue(address.waitForExistence(timeout: 10))
        address.tap()
        address.typeText(email)
        let secret = app.secureTextFields["비밀번호"]
        secret.tap()
        secret.typeText(password)
        app.buttons["로그인"].tap()
        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 15))
        dismissPasswordPrompt(in: app, signup: false)
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["일정 추가"].waitForExistence(timeout: 15))
        app.tabBars.buttons["동기화"].tap()
        XCTAssertTrue(app.staticTexts["미전송 0개"].waitForExistence(timeout: 10))

        let session = try await qa.request("/api/v2/auth/mobile/login", body: ["email": email, "password": password])
        let bearer = try XCTUnwrap(session["accessToken"] as? String)
        let rows = try await qa.rows(bearer)
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows.first?["id"] as? String, record["id"] as? String)
        XCTAssertEqual(rows.first?["revision"] as? String, "1")
        let receipt = try await qa.request("/api/v2/sync/operations/\(operationID)", bearer: bearer)
        XCTAssertTrue(NSDictionary(dictionary: receipt).isEqual(to: original))
    }
}
