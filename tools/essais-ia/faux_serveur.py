#!/usr/bin/env python3
"""Faux serveur pour essayer les trois clients de l'assistant IA sans reseau ni cle.
   Usage : python3 faux_serveur.py [port]      (defaut 18080)
   /ollama/...  protocole d'Ollama      /claude/...  API Messages d'Anthropic
   /openai/...  protocole "chat completions"      Cle attendue : "bonne-cle"."""
import json, sys, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MORCEAUX = ["Voici ", "une réponse ", "avec « accents » ", "et du code :\n```c\ngx_init();\n```\n"]

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def envoyer(self, code, corps, typ="application/json"):
        b = corps.encode("utf-8")
        self.send_response(code); self.send_header("Content-Type", typ); self.send_header("Content-Length", str(len(b)))
        self.end_headers(); self.wfile.write(b)
    def flux(self, lignes, pause=0.0):
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()
        try:
            for l in lignes:
                b = (l + "\n").encode("utf-8")
                self.wfile.write(b"%x\r\n" % len(b) + b + b"\r\n"); self.wfile.flush()
                time.sleep(pause)
            self.wfile.write(b"0\r\n\r\n")
        except (BrokenPipeError, ConnectionResetError):
            pass                                  # le client a arrete la generation
    def do_GET(self):
        p = self.path
        if p == "/ollama/api/tags":
            self.envoyer(200, json.dumps({"models": [{"name": "fanou-expert:latest", "details": {"family": "qwen2"}}, {"name": "fanou-coder:latest"}]}))
        elif p.startswith("/claude/v1/models"):
            if self.headers.get("x-api-key") != "bonne-cle" or not self.headers.get("anthropic-version"):
                return self.envoyer(401, json.dumps({"type": "error", "error": {"type": "authentication_error", "message": "invalid x-api-key"}}))
            self.envoyer(200, json.dumps({"data": [{"type": "model", "id": "modele-a", "display_name": "Modèle A"}, {"type": "model", "id": "modele-b", "display_name": "B"}],
                                          "has_more": False, "first_id": "modele-a", "last_id": "modele-b"}))
        elif p == "/openai/v1/models":
            if self.headers.get("Authorization") != "Bearer bonne-cle":
                return self.envoyer(401, json.dumps({"error": {"message": "Incorrect API key provided", "type": "invalid_request_error"}}))
            self.envoyer(200, json.dumps({"object": "list", "data": [{"id": "gpt-x", "object": "model"}, {"id": "mistral-y", "object": "model"}]}))
        else:
            self.envoyer(404, "{}")
    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        req = json.loads(self.rfile.read(n).decode("utf-8"))        # doit etre du JSON valide
        with open("/tmp/derniere_requete.json", "w", encoding="utf-8") as f: json.dump({"path": self.path, "body": req}, f, ensure_ascii=False)
        p, modele = self.path, req.get("model")
        lent = modele == "lent"
        if p == "/ollama/api/chat":
            if modele == "inconnu": return self.envoyer(404, json.dumps({"error": "model 'inconnu' not found"}))
            l = [json.dumps({"model": modele, "message": {"role": "assistant", "content": m}, "done": False}) for m in MORCEAUX * (50 if lent else 1)]
            l.append(json.dumps({"model": modele, "message": {"role": "assistant", "content": ""}, "done": True}))
            self.flux(l, 0.05 if lent else 0)
        elif p == "/claude/v1/messages":
            if self.headers.get("x-api-key") != "bonne-cle":
                return self.envoyer(401, json.dumps({"type": "error", "error": {"type": "authentication_error", "message": "invalid x-api-key"}}))
            assert "max_tokens" in req and all(m["role"] != "system" for m in req["messages"]), "format Claude"
            if modele == "inconnu": return self.envoyer(404, json.dumps({"type": "error", "error": {"type": "not_found_error", "message": "model: inconnu"}}))
            l = ["event: message_start", 'data: ' + json.dumps({"type": "message_start", "message": {"id": "msg_1", "type": "message", "role": "assistant", "content": [], "model": modele}}), "",
                 "event: content_block_start", 'data: ' + json.dumps({"type": "content_block_start", "index": 0, "content_block": {"type": "text", "text": ""}}), "",
                 "event: ping", 'data: {"type": "ping"}', ""]
            for m in MORCEAUX:
                l += ["event: content_block_delta", "data: " + json.dumps({"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": m}}), ""]
            if modele == "surcharge":
                l += ["event: error", 'data: ' + json.dumps({"type": "error", "error": {"type": "overloaded_error", "message": "Overloaded"}}), ""]
            l += ["event: content_block_stop", 'data: {"type":"content_block_stop","index":0}', "",
                  "event: message_delta", 'data: ' + json.dumps({"type": "message_delta", "delta": {"stop_reason": "end_turn"}, "usage": {"output_tokens": 12}}), "",
                  "event: message_stop", 'data: {"type":"message_stop"}', ""]
            self.flux(l)
        elif p == "/openai/v1/chat/completions":
            if self.headers.get("Authorization") != "Bearer bonne-cle":
                return self.envoyer(401, json.dumps({"error": {"message": "Incorrect API key provided"}}))
            l = ["data: " + json.dumps({"id": "c1", "choices": [{"index": 0, "delta": {"role": "assistant", "content": None}}]}), ""]
            for m in MORCEAUX:
                l += ["data: " + json.dumps({"id": "c1", "choices": [{"index": 0, "delta": {"content": m}, "finish_reason": None}]}), ""]
            l += ["data: " + json.dumps({"id": "c1", "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}]}), "", "data: [DONE]", ""]
            self.flux(l)
        else:
            self.envoyer(404, "{}")

ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 18080), H).serve_forever()
