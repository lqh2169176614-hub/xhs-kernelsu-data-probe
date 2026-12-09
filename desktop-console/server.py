from __future__ import annotations

import argparse
import http.client
import ipaddress
import json
import mimetypes
import secrets
import threading
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parent
PORT = 39121
PHONE_PATH = "/api/v1/exchange"
PRIVATE_NETWORKS = tuple(ipaddress.ip_network(value) for value in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"))


class PhoneRelayError(ValueError):
    pass


def relay_encrypted(ip, port, packet):
    """Forward an opaque AES-GCM envelope to the phone; never decrypt it here."""
    if not isinstance(ip, str):
        raise PhoneRelayError("请输入手机 WebUI 显示的局域网 IPv4 地址")
    try:
        address = ipaddress.ip_address(ip)
    except ValueError as error:
        raise PhoneRelayError("局域网地址必须是手机 WebUI 显示的 IPv4 地址") from error
    if not isinstance(address, ipaddress.IPv4Address) or not any(address in network for network in PRIVATE_NETWORKS):
        raise PhoneRelayError("只允许连接手机的 RFC1918 私网 IPv4 地址")
    if type(port) is not int or port != PORT:
        raise PhoneRelayError("手机服务端口无效")
    if not isinstance(packet, dict) or set(packet) != {"nonce", "ciphertext"}:
        raise PhoneRelayError("加密请求格式无效")
    if not all(isinstance(packet.get(key), str) for key in ("nonce", "ciphertext")):
        raise PhoneRelayError("加密请求格式无效")
    encoded = json.dumps(packet, separators=(",", ":")).encode("utf-8")
    if len(encoded) > 100000:
        raise PhoneRelayError("加密请求过大")

    connection = http.client.HTTPConnection(str(address), port, timeout=6)
    try:
        connection.request("POST", PHONE_PATH, body=encoded,
                           headers={"Content-Type": "application/json", "Connection": "close"})
        response = connection.getresponse()
        if response.status != 200:
            response.read(4096)
            raise PhoneRelayError("手机局域网服务拒绝了连接；请确认服务已开启且两台设备位于同一 Wi-Fi")
        body = response.read(100001)
        if len(body) > 100000:
            raise PhoneRelayError("手机返回的加密数据超过大小限制")
        result = json.loads(body.decode("utf-8"))
        if not isinstance(result, dict) or set(result) != {"nonce", "ciphertext"}:
            raise PhoneRelayError("手机返回的加密数据格式无效")
        return result
    except (OSError, TimeoutError, http.client.HTTPException, json.JSONDecodeError) as error:
        raise PhoneRelayError("无法连接手机 Wi-Fi 服务；请检查地址、服务状态和同一局域网连接") from error
    finally:
        connection.close()


def make_handler(port, token):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, _format, *_args):
            pass

        def valid_host(self):
            actual_port = self.server.server_port
            return self.headers.get("Host", "") in (f"127.0.0.1:{actual_port}", f"localhost:{actual_port}")

        def reply(self, value, status=200, mime="application/json; charset=utf-8"):
            if isinstance(value, bytes):
                data = value
            elif mime.startswith("application/json"):
                data = json.dumps(value, ensure_ascii=False).encode("utf-8")
            else:
                data = str(value).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", mime)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("X-Frame-Options", "SAMEORIGIN")
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            if not self.valid_host():
                return self.reply({"error": "Invalid local host"}, 403)
            path = urlsplit(self.path).path
            if path == "/api/state":
                return self.reply({"csrf": token})
            allowed = {
                "/": "phone.html", "/phone/": "phone.html", "/phone": "phone.html",
                "/phone.html": "phone.html", "/phone.js": "phone.js", "/phone.css": "phone.css",
            }
            relative = allowed.get(path)
            if relative is None:
                return self.reply({"error": "Not found"}, 404)
            file = ROOT / relative
            mime = mimetypes.guess_type(str(file))[0] or "text/plain"
            return self.reply(file.read_bytes(), mime=mime + "; charset=utf-8")

        def do_POST(self):
            actual_port = self.server.server_port
            allowed_origins = (f"http://127.0.0.1:{actual_port}", f"http://localhost:{actual_port}")
            origin = self.headers.get("Origin")
            if (not self.valid_host() or self.headers.get("X-Local-Token") != token
                    or origin is not None and origin not in allowed_origins):
                return self.reply({"error": "本地授权校验失败，请刷新页面"}, 403)
            try:
                if urlsplit(self.path).path != "/api/phone/wifi":
                    return self.reply({"error": "Not found"}, 404)
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 <= length <= 16384:
                    raise PhoneRelayError("请求内容过大")
                body = json.loads(self.rfile.read(length) or b"{}")
                if not isinstance(body, dict):
                    raise PhoneRelayError("请求必须是 JSON 对象")
                return self.reply({"packet": relay_encrypted(body.get("ip"), body.get("port"), body.get("packet"))})
            except (ValueError, json.JSONDecodeError) as error:
                return self.reply({"error": str(error)}, 400)

    return Handler


def main():
    parser = argparse.ArgumentParser(description="小红书 KernelSU 本地 Wi-Fi 控制台")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    token = secrets.token_urlsafe(32)
    try:
        server = ThreadingHTTPServer(("127.0.0.1", args.port), make_handler(args.port, token))
    except OSError:
        if args.port != 8765:
            raise
        server = ThreadingHTTPServer(("127.0.0.1", 0), make_handler(0, token))
    server.daemon_threads = True
    url = f"http://127.0.0.1:{server.server_port}/phone/"
    print(f"手机控制台已启动：{url}", flush=True)
    threading.Timer(0.8, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
