import CryptoKit
import Darwin
import Foundation
import HermodPhone
import Security

/// The way to the machine that serves the page. It believes the authority of the house and nobody else; under a name
/// that everybody believes there is none, and then it believes what the iPhone believes.
final class Page: NSObject, URLSessionDelegate {
    let base: String
    let authority: Data?
    private let connectTimeout: TimeInterval?
    private var session: URLSession!

    init(base: String, authority: Data?, connectTimeout: TimeInterval? = nil) {
        self.base = base
        self.authority = authority
        self.connectTimeout = connectTimeout
        super.init()
        session = URLSession(configuration: .ephemeral, delegate: self, delegateQueue: nil)
    }

    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge, completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust, let trust = challenge.protectionSpace.serverTrust, let authority else {
            completionHandler(.performDefaultHandling, nil)
            return
        }
        guard let anchor = SecCertificateCreateWithData(nil, authority as CFData) else { completionHandler(.cancelAuthenticationChallenge, nil); return }
        SecTrustSetAnchorCertificates(trust, [anchor] as CFArray)
        SecTrustSetAnchorCertificatesOnly(trust, true)
        if SecTrustEvaluateWithError(trust, nil) { completionHandler(.useCredential, URLCredential(trust: trust)) } else { completionHandler(.cancelAuthenticationChallenge, nil) }
    }

    private func asked(_ request: URLRequest) -> (Int, Data)? {
        var got: (Int, Data)?
        let done = DispatchSemaphore(value: 0)
        session.dataTask(with: request) { data, answer, _ in
            if let data, let answer = answer as? HTTPURLResponse { got = (answer.statusCode, data) }
            done.signal()
        }.resume()
        done.wait()
        return got
    }

    /// Fast bounded TCP reachability probe so a blackholed LAN IP fails over in seconds rather than waiting 40s for URLSession.
    private static func tcpReachable(_ url: URL, timeout: TimeInterval) -> Bool {
        guard let host = url.host, !host.isEmpty else { return false }
        let port = String(url.port ?? 443)
        var hints = addrinfo()
        hints.ai_socktype = SOCK_STREAM
        var result: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, port, &hints, &result) == 0, let first = result else { return false }
        defer { freeaddrinfo(first) }
        let deadline = Date().addingTimeInterval(timeout)
        var cur: UnsafeMutablePointer<addrinfo>? = first
        while let info = cur {
            cur = info.pointee.ai_next
            let remaining = deadline.timeIntervalSinceNow
            if remaining <= 0 { break }
            let leftMs = Int32(max(100, remaining * 1000))
            let fd = Darwin.socket(info.pointee.ai_family, info.pointee.ai_socktype, info.pointee.ai_protocol)
            if fd < 0 { continue }
            defer { Darwin.close(fd) }
            let flags = fcntl(fd, F_GETFL, 0)
            if flags >= 0 { _ = fcntl(fd, F_SETFL, flags | O_NONBLOCK) }
            let rc = Darwin.connect(fd, info.pointee.ai_addr, info.pointee.ai_addrlen)
            if rc == 0 { return true }
            if errno != EINPROGRESS { continue }
            var pfd = pollfd(fd: fd, events: Int16(POLLOUT), revents: 0)
            if Darwin.poll(&pfd, 1, leftMs) > 0 {
                var err: Int32 = 0
                var len = socklen_t(MemoryLayout<Int32>.size)
                if getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &len) == 0, err == 0 { return true }
            }
        }
        return false
    }

    /// POST as the page's machine wants it. Nothing where it was not reached.
    func post(_ path: String, _ json: String) -> Reply? {
        guard let url = URL(string: base + path) else { return nil }
        if let connectTimeout, !Self.tcpReachable(url, timeout: connectTimeout) { return nil }
        var request = URLRequest(url: url, timeoutInterval: 40) // the machine holds a question for up to twenty seconds
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(json.utf8)
        guard let (status, body) = asked(request) else { return nil }
        return Reply(status: Int32(status), body: String(decoding: body, as: UTF8.self))
    }

    func words() -> String? {
        guard let url = URL(string: base + "/words.txt"), let (status, body) = asked(URLRequest(url: url, timeoutInterval: 20)), status == 200 else { return nil }
        return String(decoding: body, as: UTF8.self)
    }

    var transport: Transport { HeldTransport { [self] path, json in post(path, json) } }

    /// The authority that the machine at an address shows, taken at its word, and only if it signed the certificate
    /// that the machine shows with it. Nothing for a page under a certificate that is not the house's own.
    static func shown(_ base: String) -> Data? {
        final class Blind: NSObject, URLSessionDelegate {
            var trust: SecTrust?
            func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge, completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
                guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust, let trust = challenge.protectionSpace.serverTrust else { completionHandler(.performDefaultHandling, nil); return }
                self.trust = trust // looked at below, and believed by nobody else
                completionHandler(.useCredential, URLCredential(trust: trust))
            }
        }
        guard let url = URL(string: base + "/hermod.crt") else { return nil }
        let blind = Blind()
        let session = URLSession(configuration: .ephemeral, delegate: blind, delegateQueue: nil)
        var got: Data?
        let done = DispatchSemaphore(value: 0)
        session.dataTask(with: URLRequest(url: url, timeoutInterval: 10)) { data, answer, _ in
            if let data, (answer as? HTTPURLResponse)?.statusCode == 200 { got = data }
            done.signal()
        }.resume()
        done.wait()
        guard let got, let trust = blind.trust, let anchor = SecCertificateCreateWithData(nil, got as CFData) else { return nil }
        SecTrustSetAnchorCertificates(trust, [anchor] as CFArray)
        SecTrustSetAnchorCertificatesOnly(trust, true)
        return SecTrustEvaluateWithError(trust, nil) ? got : nil
    }

    /// What an authority is known by, for somebody to compare.
    static func print(_ authority: Data) -> String { SHA256.hash(data: authority).map { String(format: "%02x", $0) }.joined(separator: ":") }
}
