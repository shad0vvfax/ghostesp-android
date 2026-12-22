package com.ghostesp.companion.data

data class PortalPreset(val label: String, val html: String)

object PortalPresets {
    val all: List<PortalPreset> = listOf(
        PortalPreset(
            label = "Simple sign-in",
            html = """
                <!doctype html>
                <html>
                <head><meta charset="utf-8"><title>Sign in</title>
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                  body{font-family:system-ui;margin:0;padding:24px;background:#f4f5f7;color:#111}
                  .card{max-width:360px;margin:12vh auto;background:#fff;padding:24px;border-radius:12px;box-shadow:0 2px 16px rgba(0,0,0,.08)}
                  input,button{display:block;width:100%;padding:12px;margin-top:10px;font-size:16px;box-sizing:border-box}
                  button{background:#111;color:#fff;border:0;border-radius:8px}
                </style></head>
                <body><div class="card">
                  <h2>Sign in to continue</h2>
                  <form method="post" action="/">
                    <input name="user" placeholder="Email or username" autofocus>
                    <input name="pass" type="password" placeholder="Password">
                    <button type="submit">Continue</button>
                  </form>
                </div></body></html>
            """.trimIndent(),
        ),
        PortalPreset(
            label = "Wi-Fi reconnect",
            html = """
                <!doctype html>
                <html>
                <head><meta charset="utf-8"><title>Wi-Fi</title>
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                  body{font-family:system-ui;background:#fff;color:#111;margin:0;padding:24px}
                  .box{max-width:360px;margin:10vh auto}
                  input,button{display:block;width:100%;padding:12px;margin-top:10px;font-size:16px;box-sizing:border-box}
                  button{background:#2a6fff;color:#fff;border:0;border-radius:8px}
                  .net{padding:12px;border:1px solid #eee;border-radius:8px;margin-top:12px}
                </style></head>
                <body><div class="box">
                  <h2>Wi-Fi password required</h2>
                  <p>Your device has been disconnected. Re-enter the network password to continue.</p>
                  <div class="net"><strong>Network</strong><div id="ssid">Home</div></div>
                  <form method="post" action="/">
                    <input name="pass" type="password" placeholder="Wi-Fi password" autofocus>
                    <button type="submit">Reconnect</button>
                  </form>
                </div></body></html>
            """.trimIndent(),
        ),
        PortalPreset(
            label = "Firmware update",
            html = """
                <!doctype html>
                <html>
                <head><meta charset="utf-8"><title>System Update</title>
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                  body{font-family:system-ui;background:#0b1220;color:#eef2ff;margin:0;padding:24px}
                  .card{max-width:380px;margin:12vh auto;background:#111a2e;padding:24px;border-radius:14px}
                  button{display:block;width:100%;padding:14px;margin-top:14px;font-size:16px;background:#3b82f6;color:#fff;border:0;border-radius:10px}
                  input{display:block;width:100%;padding:12px;margin-top:10px;font-size:16px;box-sizing:border-box;background:#0b1220;color:#eef2ff;border:1px solid #334}
                </style></head>
                <body><div class="card">
                  <h2>System update required</h2>
                  <p>A security update is available. Sign in to apply it.</p>
                  <form method="post" action="/">
                    <input name="user" placeholder="Account">
                    <input name="pass" type="password" placeholder="Password">
                    <button type="submit">Install update</button>
                  </form>
                </div></body></html>
            """.trimIndent(),
        ),
        PortalPreset(
            label = "Blank",
            html = """
                <!doctype html>
                <html><head><meta charset="utf-8"><title>Portal</title></head>
                <body><h1>Captive portal</h1><p>Replace this with your own HTML.</p></body></html>
            """.trimIndent(),
        ),
    )
}
