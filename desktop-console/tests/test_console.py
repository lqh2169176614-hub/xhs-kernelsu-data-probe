import json
import sys
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).parents[1]))
from server import make_handler, relay_encrypted, PhoneRelayError


class RelayTests(unittest.TestCase):
    def test_only_private_ipv4_and_opaque_envelopes_are_forwarded(self):
        packet = {"nonce": "AA", "ciphertext": "ciphertext-only"}
        response = Mock(status=200)
        response.read.return_value = json.dumps(packet).encode()
        connection = Mock()
        connection.getresponse.return_value = response
        with patch("server.http.client.HTTPConnection", return_value=connection):
            self.assertEqual(relay_encrypted("192.168.1.23", 39121, packet), packet)
        connection.request.assert_called_once_with("POST", "/api/v1/exchange",
            body=json.dumps(packet, separators=(",", ":")).encode(),
            headers={"Content-Type": "application/json", "Connection": "close"})
        for address in ("8.8.8.8", "127.0.0.1", "169.254.1.2", "phone.local", "192.168.1.2;whoami"):
            with self.subTest(address=address), self.assertRaises(PhoneRelayError):
                relay_encrypted(address, 39121, packet)
        with self.assertRaises(PhoneRelayError):
            relay_encrypted("192.168.1.23", 80, packet)
        with self.assertRaises(PhoneRelayError):
            relay_encrypted("192.168.1.23", 39121, {"key": "must-not-be-forwarded"})


class LocalHttpTests(unittest.TestCase):
    def setUp(self):
        self.token = "local-test-token"
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(0, self.token))
        self.port = self.server.server_port
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        self.url = f"http://127.0.0.1:{self.port}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()

    def test_console_assets_and_local_token(self):
        with self.opener.open(self.url + "/phone/") as response:
            html = response.read().decode()
            self.assertIn("不插线", html)
        with self.opener.open(self.url + "/phone.js") as response:
            self.assertIn("AES-GCM", response.read().decode())
        with self.opener.open(self.url + "/api/state") as response:
            self.assertEqual(json.load(response)["csrf"], self.token)

    def test_wifi_proxy_requires_same_origin_token(self):
        packet = {"nonce": "opaque", "ciphertext": "opaque"}
        with patch("server.relay_encrypted", return_value=packet) as relay:
            body = json.dumps({"ip": "192.168.1.23", "port": 39121, "packet": packet}).encode()
            request = urllib.request.Request(self.url + "/api/phone/wifi", body,
                {"Content-Type": "application/json", "X-Local-Token": self.token,
                 "Origin": self.url})
            with self.opener.open(request) as response:
                self.assertEqual(json.load(response)["packet"], packet)
            relay.assert_called_once_with("192.168.1.23", 39121, packet)

        bad = urllib.request.Request(self.url + "/api/phone/wifi", b"{}", {"Content-Type": "application/json"})
        with self.assertRaises(urllib.error.HTTPError) as error:
            self.opener.open(bad)
        self.assertEqual(error.exception.code, 403)
        error.exception.close()


if __name__ == "__main__":
    unittest.main()
