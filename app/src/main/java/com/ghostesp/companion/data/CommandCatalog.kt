package com.ghostesp.companion.data

enum class Category(val label: String) {
    WIFI("Wi-Fi"),
    BLE("BLE"),
    CHAMELEON("Chameleon Ultra"),
    COMM("Communication"),
    SD("SD Card"),
    LED("LED & RGB"),
    GPS("GPS"),
    PORTAL("Evil Portal"),
    PRINTER("Printer / Cast"),
    CAPTURE("Capture"),
    BEACON("Beacon Spam"),
    ATTACK("Attacks"),
    SCANNERS("Network Scanners"),
    BADUSB("BadUSB (HID)"),
    SHELL("Shell / System"),
    MISC("Misc"),
}

data class CommandPreset(val label: String, val line: String)

data class Command(
    val name: String,
    val category: Category,
    val description: String,
    val usage: String,
    val presets: List<CommandPreset> = emptyList(),
) {
    val defaultLine: String get() = presets.firstOrNull()?.line ?: name
}

object CommandCatalog {
    val all: List<Command> = buildList {
        // ─── Wi-Fi ───────────────────────────────────────────────────────────
        add(Command("scanap", Category.WIFI, "Start a Wi-Fi access point scan.",
            "scanap [seconds]",
            listOf(
                CommandPreset("Scan APs", "scanap"),
                CommandPreset("Scan APs (10s)", "scanap 10"),
                CommandPreset("Scan APs (30s)", "scanap 30"),
            )))
        add(Command("scansta", Category.WIFI, "Scan for Wi-Fi stations (hops channels).",
            "scansta",
            listOf(CommandPreset("Scan stations", "scansta"))))
        add(Command("stopscan", Category.WIFI, "Stop any ongoing Wi-Fi scan.",
            "stopscan",
            listOf(CommandPreset("Stop scan", "stopscan"))))
        add(Command("scanall", Category.WIFI, "Combined AP and station scan.",
            "scanall [seconds]",
            listOf(
                CommandPreset("Scan all", "scanall"),
                CommandPreset("Scan all (15s)", "scanall 15"),
            )))
        add(Command("list", Category.WIFI, "List scan results or connected stations.",
            "list -a | list -s | list -airtags",
            listOf(
                CommandPreset("List APs", "list -a"),
                CommandPreset("List stations", "list -s"),
                CommandPreset("List AirTags", "list -airtags"),
            )))
        add(Command("select", Category.WIFI, "Select AP, station or AirTag by index.",
            "select -a <idx[,idx,...]> | select -s <idx> | select -airtag <idx>",
            listOf(
                CommandPreset("Select AP 1", "select -a 1"),
                CommandPreset("Select station 1", "select -s 1"),
            )))
        add(Command("attack", Category.WIFI, "Launch an attack. Supports multiple selected APs with 'select -a 1,2,3'.",
            "attack -d|-hsd|-c|-e|-p|-b|-a|-s",
            listOf(
                CommandPreset("Deauth", "attack -d"),
                CommandPreset("Handshake + deauth", "attack -hsd"),
                CommandPreset("Channel switch", "attack -c"),
                CommandPreset("EAPOL logoff", "attack -e"),
                CommandPreset("Probe flood", "attack -p"),
                CommandPreset("Bad msg", "attack -b"),
                CommandPreset("Auth flood", "attack -a"),
                CommandPreset("SAE flood", "attack -s"),
            )))
        add(Command("stopdeauth", Category.WIFI, "Stop deauth attack (legacy alias for stopreconnect).",
            "stopdeauth",
            listOf(CommandPreset("Stop deauth", "stopdeauth"))))
        add(Command("reconnect", Category.WIFI, "Reconnect test: deauth/disassoc frames to test client reconnection; -hsd also records handshakes.",
            "reconnect [-hsd]",
            listOf(
                CommandPreset("Reconnect test", "reconnect"),
                CommandPreset("Handshake + reconnect", "reconnect -hsd"),
            )))
        add(Command("stopreconnect", Category.WIFI, "Stop reconnect and other running Wi-Fi tests.",
            "stopreconnect",
            listOf(CommandPreset("Stop", "stopreconnect"))))
        add(Command("wifitest", Category.WIFI, "Wi-Fi test suite (new primary name; `attack` is the legacy alias).",
            "wifitest -d|-hsd|-c|-e|-p|-b|-a|-s",
            listOf(
                CommandPreset("Reconnect", "wifitest -d"),
                CommandPreset("Handshake + reconnect", "wifitest -hsd"),
                CommandPreset("Channel switch", "wifitest -c"),
                CommandPreset("EAPOL logoff", "wifitest -e"),
                CommandPreset("Probe flood", "wifitest -p"),
                CommandPreset("Bad msg", "wifitest -b"),
                CommandPreset("Auth flood", "wifitest -a"),
                CommandPreset("SAE flood (C5/C6)", "wifitest -s"),
            )))
        add(Command("forgetwifi", Category.WIFI, "Forget saved Wi-Fi credentials and disconnect.",
            "forgetwifi",
            listOf(CommandPreset("Forget", "forgetwifi"))))
        add(Command("wpa3check", Category.WIFI, "Passive WPA3/PMF/cipher check on selected AP, or summary table for all APs.",
            "wpa3check",
            listOf(CommandPreset("Run WPA3 check", "wpa3check"))))
        add(Command("hop", Category.WIFI, "Country-aware channel hop plan.",
            "hop [auto|all|basic|custom <ch>|<ch>]",
            listOf(
                CommandPreset("Show", "hop"),
                CommandPreset("Auto", "hop auto"),
                CommandPreset("All", "hop all"),
                CommandPreset("Basic 1,6,11", "hop basic"),
            )))
        add(Command("congestion", Category.WIFI, "Show Wi-Fi channel congestion chart.",
            "congestion",
            listOf(CommandPreset("Congestion", "congestion"))))
        add(Command("connect", Category.WIFI, "Connect to a Wi-Fi network and save credentials.",
            "connect <SSID> [Password]",
            listOf(CommandPreset("Connect <SSID> <pwd>", "connect SSID PASSWORD"))))
        add(Command("autoreconnect", Category.WIFI, "Toggle Wi-Fi station auto-reconnect.",
            "autoreconnect <on|off>",
            listOf(
                CommandPreset("On", "autoreconnect on"),
                CommandPreset("Off", "autoreconnect off"),
            )))
        add(Command("apcred", Category.WIFI, "Change or reset GhostNet AP credentials.",
            "apcred <ssid> <pwd> | apcred -r",
            listOf(CommandPreset("Reset to defaults", "apcred -r"))))
        add(Command("apenable", Category.WIFI, "Enable/disable the Access Point across reboots.",
            "apenable <on|off>",
            listOf(
                CommandPreset("On", "apenable on"),
                CommandPreset("Off", "apenable off"),
            )))
        add(Command("listenprobes", Category.WIFI, "Listen for and log probe requests.",
            "listenprobes [channel] [stop]",
            listOf(
                CommandPreset("All channels", "listenprobes"),
                CommandPreset("Stop", "listenprobes stop"),
            )))
        add(Command("karma", Category.WIFI, "Karma attack: respond to probe requests.",
            "karma start [ssid...] | karma stop",
            listOf(
                CommandPreset("Start", "karma start"),
                CommandPreset("Stop", "karma stop"),
            )))
        add(Command("trackap", Category.WIFI, "Track selected AP signal strength (RSSI).",
            "trackap",
            listOf(CommandPreset("Track AP", "trackap"))))
        add(Command("tracksta", Category.WIFI, "Track selected station signal strength (RSSI).",
            "tracksta",
            listOf(CommandPreset("Track station", "tracksta"))))
        add(Command("setcountry", Category.WIFI, "Set the Wi-Fi country code.",
            "setcountry <CC>",
            listOf(
                CommandPreset("US", "setcountry US"),
                CommandPreset("GB", "setcountry GB"),
                CommandPreset("JP", "setcountry JP"),
                CommandPreset("World-safe 01", "setcountry 01"),
            )))
        add(Command("wdstream", Category.WIFI, "Stream WiFi/BLE observations over serial for wardriving. Dual needs PSRAM.",
            "wdstream start [-wifi] [-ble] [-i <ms>] [-ch auto|1|1,6,11] | stop | status",
            listOf(
                CommandPreset("Start Wi-Fi", "wdstream start -wifi -i 1000"),
                CommandPreset("Start BLE", "wdstream start -ble -i 1000"),
                CommandPreset("Status", "wdstream status"),
                CommandPreset("Stop", "wdstream stop"),
            )))
        add(Command("sweep", Category.WIFI, "Full environment sweep to SD card.",
            "sweep [-w sec] [-b sec]",
            listOf(
                CommandPreset("Default sweep", "sweep"),
                CommandPreset("Wi-Fi 10s / BLE 10s", "sweep -w 10 -b 10"),
            )))
        add(Command("pineap", Category.WIFI, "Detect Wi-Fi Pineapples.",
            "pineap [-s]",
            listOf(
                CommandPreset("Start", "pineap"),
                CommandPreset("Stop", "pineap -s"),
            )))

        // ─── Beacon Spam ─────────────────────────────────────────────────────
        add(Command("beaconspam", Category.BEACON, "Beacon spam with different modes.",
            "beaconspam [-r|-rr|-l|<SSID>]",
            listOf(
                CommandPreset("Random", "beaconspam -r"),
                CommandPreset("Rickroll", "beaconspam -rr"),
                CommandPreset("AP List", "beaconspam -l"),
            )))
        add(Command("stopspam", Category.BEACON, "Stop ongoing beacon spam.",
            "stopspam",
            listOf(CommandPreset("Stop", "stopspam"))))
        add(Command("beaconadd", Category.BEACON, "Add SSID to beacon list.",
            "beaconadd <SSID>",
            listOf(CommandPreset("Add <SSID>", "beaconadd SSID"))))
        add(Command("beaconremove", Category.BEACON, "Remove SSID from beacon list.",
            "beaconremove <SSID>",
            listOf(CommandPreset("Remove <SSID>", "beaconremove SSID"))))
        add(Command("beaconclear", Category.BEACON, "Clear beacon list.",
            "beaconclear",
            listOf(CommandPreset("Clear", "beaconclear"))))
        add(Command("beaconshow", Category.BEACON, "Show the beacon list.",
            "beaconshow",
            listOf(CommandPreset("Show", "beaconshow"))))
        add(Command("beaconspamlist", Category.BEACON, "Start beacon spam using the list.",
            "beaconspamlist",
            listOf(CommandPreset("Start", "beaconspamlist"))))

        // ─── BLE ─────────────────────────────────────────────────────────────
        add(Command("blescan", Category.BLE, "BLE scanning (multiple modes).",
            "blescan [-f|-ds|-a|-adv|-oui <prefix>|-vendor <v>|-g|-r|-s]",
            listOf(
                CommandPreset("Find Flippers", "blescan -f"),
                CommandPreset("Spam detector", "blescan -ds"),
                CommandPreset("AirTag scanner", "blescan -a"),
                CommandPreset("Parsed advertisers", "blescan -adv"),
                CommandPreset("GATT scanner", "blescan -g"),
                CommandPreset("Raw packets", "blescan -r"),
                CommandPreset("Stop", "blescan -s"),
            )))
        add(Command("bledetect", Category.BLE, "Detect trackers, skimmers and beacons by signature.",
            "bledetect [-s|-l|-c|-i|-t <idx>|-u|-sp <idx>|-h]",
            listOf(
                CommandPreset("Start scan", "bledetect"),
                CommandPreset("Stop", "bledetect -s"),
                CommandPreset("List", "bledetect -l"),
                CommandPreset("Clear", "bledetect -c"),
                CommandPreset("Info", "bledetect -i"),
                CommandPreset("Untrack", "bledetect -u"),
            )))
        add(Command("blespam", Category.BLE, "BLE advertisement spam attacks.",
            "blespam [-apple|-ms|-samsung|-google|-random|-s] [-name <text>]",
            listOf(
                CommandPreset("Apple", "blespam -apple"),
                CommandPreset("Microsoft Swift Pair", "blespam -ms"),
                CommandPreset("Samsung", "blespam -samsung"),
                CommandPreset("Google Fast Pair", "blespam -google"),
                CommandPreset("Random cycle", "blespam -random"),
                CommandPreset("Stop", "blespam -s"),
            )))
        add(Command("blewardriving", Category.BLE, "BLE wardriving with GPS.",
            "blewardriving [-s]",
            listOf(
                CommandPreset("Start", "blewardriving"),
                CommandPreset("Stop", "blewardriving -s"),
            )))
        add(Command("dualwd", Category.BLE, "BLE + Wi-Fi coexistence wardriving (PSRAM only).",
            "dualwd [start|-s]",
            listOf(
                CommandPreset("Start", "dualwd start"),
                CommandPreset("Stop", "dualwd -s"),
            )))
        add(Command("listadv", Category.BLE, "List parsed BLE advertisers.",
            "listadv",
            listOf(CommandPreset("List", "listadv"))))

        // ─── Chameleon Ultra ─────────────────────────────────────────────────
        add(Command("chameleon connect", Category.CHAMELEON, "Connect to Chameleon Ultra over BLE.",
            "chameleon connect [timeout] [pin]",
            listOf(
                CommandPreset("Connect", "chameleon connect"),
                CommandPreset("Connect (20s)", "chameleon connect 20"),
            )))
        add(Command("chameleon disconnect", Category.CHAMELEON, "Disconnect from Chameleon Ultra.",
            "chameleon disconnect",
            listOf(CommandPreset("Disconnect", "chameleon disconnect"))))
        add(Command("chameleon status", Category.CHAMELEON, "Check connection status.",
            "chameleon status",
            listOf(CommandPreset("Status", "chameleon status"))))
        add(Command("chameleon scanhf", Category.CHAMELEON, "Scan HF RFID tags.",
            "chameleon scanhf",
            listOf(CommandPreset("Scan HF", "chameleon scanhf"))))
        add(Command("chameleon scanlf", Category.CHAMELEON, "Scan LF RFID tags.",
            "chameleon scanlf",
            listOf(CommandPreset("Scan LF", "chameleon scanlf"))))
        add(Command("chameleon battery", Category.CHAMELEON, "Battery info from Chameleon Ultra.",
            "chameleon battery",
            listOf(CommandPreset("Battery", "chameleon battery"))))
        add(Command("chameleon reader", Category.CHAMELEON, "Reader mode.",
            "chameleon reader",
            listOf(CommandPreset("Reader mode", "chameleon reader"))))
        add(Command("chameleon emulator", Category.CHAMELEON, "Emulator mode.",
            "chameleon emulator",
            listOf(CommandPreset("Emulator mode", "chameleon emulator"))))

        // ─── Communication ───────────────────────────────────────────────────
        add(Command("commdiscovery", Category.COMM, "Check discovery status.",
            "commdiscovery",
            listOf(CommandPreset("Discovery", "commdiscovery"))))
        add(Command("commconnect", Category.COMM, "Connect to a discovered peer ESP32.",
            "commconnect <peer_name>",
            listOf(CommandPreset("Connect <peer>", "commconnect ESP_"))))
        add(Command("commsend", Category.COMM, "Send command to connected peer ESP32.",
            "commsend <command> [data]",
            listOf(CommandPreset("Send scanap", "commsend scanap"))))
        add(Command("commstatus", Category.COMM, "Show communication status.",
            "commstatus",
            listOf(CommandPreset("Status", "commstatus"))))
        add(Command("commdisconnect", Category.COMM, "Disconnect from current peer.",
            "commdisconnect",
            listOf(CommandPreset("Disconnect", "commdisconnect"))))
        add(Command("commsetpins", Category.COMM, "Change GhostLink GPIO pins at runtime.",
            "commsetpins <tx> <rx>",
            listOf(CommandPreset("Set 4/5", "commsetpins 4 5"))))
        add(Command("glbench", Category.COMM, "Measure GhostLink throughput.",
            "glbench [send|recv|both] [kb]",
            listOf(
                CommandPreset("Both 128 KB", "glbench both 128"),
                CommandPreset("Status", "glbench status"),
                CommandPreset("Stop", "glbench stop"),
            )))
        add(Command("blebridge", Category.COMM, "BLE GhostLink bridge.",
            "blebridge [start|stop|status|pair <peer>]",
            listOf(
                CommandPreset("Start", "blebridge start"),
                CommandPreset("Status", "blebridge status"),
                CommandPreset("Stop", "blebridge stop"),
            )))

        // ─── SD Card ─────────────────────────────────────────────────────────
        add(Command("sd status", Category.SD, "SD mount status.",
            "sd status",
            listOf(CommandPreset("Status", "sd status"))))
        add(Command("sd list", Category.SD, "List files with indices.",
            "sd list [path]",
            listOf(CommandPreset("List /", "sd list /"))))
        add(Command("sd info", Category.SD, "Show file/dir details.",
            "sd info <idx|path>",
            listOf(CommandPreset("Info <idx>", "sd info 1"))))
        add(Command("sd size", Category.SD, "Get file size.",
            "sd size <idx|path>",
            listOf(CommandPreset("Size <idx>", "sd size 1"))))
        add(Command("sd read", Category.SD, "Read file chunked.",
            "sd read <idx|path> [offset] [length] [--base64]",
            listOf(CommandPreset("Read <idx>", "sd read 1"))))
        add(Command("sd tree", Category.SD, "Recursive listing.",
            "sd tree [path] [depth]",
            listOf(CommandPreset("Tree", "sd tree /"))))
        add(Command("sd rm", Category.SD, "Delete file or empty directory.",
            "sd rm <idx|path>",
            listOf(CommandPreset("Remove <idx>", "sd rm 1"))))
        add(Command("sd mkdir", Category.SD, "Create directory.",
            "sd mkdir <path>",
            listOf(CommandPreset("Mkdir", "sd mkdir /newdir"))))
        add(Command("sd_config", Category.SD, "Show current SD GPIO pin configuration.",
            "sd_config",
            listOf(CommandPreset("Config", "sd_config"))))
        add(Command("sd write", Category.SD, "Create or overwrite a file with base64-encoded data.",
            "sd write <path> <base64>",
            listOf(CommandPreset("Help", "sd write"))))
        add(Command("sd append", Category.SD, "Append base64-encoded data to a file.",
            "sd append <path> <base64>",
            listOf(CommandPreset("Help", "sd append"))))
        add(Command("sd_pins_mmc", Category.SD, "Set GPIO pins for SDMMC mode.",
            "sd_pins_mmc <clk> <cmd> <d0> <d1> <d2> <d3>",
            listOf(CommandPreset("Help", "sd_pins_mmc"))))
        add(Command("sd_pins_spi", Category.SD, "Set GPIO pins for SPI mode.",
            "sd_pins_spi <cs> <clk> <miso> <mosi>",
            listOf(CommandPreset("Help", "sd_pins_spi"))))
        add(Command("sd_save_config", Category.SD, "Save SD pin config to NVS.",
            "sd_save_config",
            listOf(CommandPreset("Save", "sd_save_config"))))

        // ─── LED & RGB ───────────────────────────────────────────────────────
        add(Command("rgbmode", Category.LED, "Control LED effects.",
            "rgbmode <rainbow|police|strobe|knight|off|color>",
            listOf(
                CommandPreset("Rainbow", "rgbmode rainbow"),
                CommandPreset("Police", "rgbmode police"),
                CommandPreset("Strobe", "rgbmode strobe"),
                CommandPreset("Knight", "rgbmode knight"),
                CommandPreset("Off", "rgbmode off"),
            )))
        add(Command("setrgbpins", Category.LED, "Change RGB LED pins.",
            "setrgbpins <r> <g> <b>",
            listOf(CommandPreset("Set 1/2/3", "setrgbpins 1 2 3"))))
        add(Command("setrgbcount", Category.LED, "LED count on strip.",
            "setrgbcount <1-512>",
            listOf(CommandPreset("1 LED", "setrgbcount 1"))))
        add(Command("setneopixelbrightness", Category.LED, "Max neopixel brightness.",
            "setneopixelbrightness <0-100>",
            listOf(
                CommandPreset("25%", "setneopixelbrightness 25"),
                CommandPreset("50%", "setneopixelbrightness 50"),
                CommandPreset("100%", "setneopixelbrightness 100"),
            )))
        add(Command("getneopixelbrightness", Category.LED, "Show current max brightness.",
            "getneopixelbrightness",
            listOf(CommandPreset("Get", "getneopixelbrightness"))))

        // ─── GPS ─────────────────────────────────────────────────────────────
        add(Command("gpsinfo", Category.GPS, "Show GPS info.",
            "gpsinfo [-s]",
            listOf(
                CommandPreset("Info", "gpsinfo"),
                CommandPreset("Short", "gpsinfo -s"),
            )))
        add(Command("gpspin", Category.GPS, "Set GPS RX pin.",
            "gpspin <pin>",
            listOf(CommandPreset("Pin", "gpspin 44"))))
        add(Command("gpsbaud", Category.GPS, "Set GPS baud rate.",
            "gpsbaud <auto|4800|9600|19200|38400|57600|115200>",
            listOf(
                CommandPreset("Auto", "gpsbaud auto"),
                CommandPreset("9600", "gpsbaud 9600"),
                CommandPreset("115200", "gpsbaud 115200"),
            )))
        add(Command("startwd", Category.GPS, "Start GPS wardriving.",
            "startwd [-s] [--active|--monitor] [--helper] [--channels <csv>] [--hop <ms>] [--weighted]",
            listOf(
                CommandPreset("Start", "startwd"),
                CommandPreset("Stop", "startwd -s"),
                CommandPreset("Active", "startwd --active"),
                CommandPreset("Monitor", "startwd --monitor"),
            )))

        // ─── Evil Portal ─────────────────────────────────────────────────────
        add(Command("startportal", Category.PORTAL, "Start an Evil Portal.",
            "startportal [FilePath] [AP_SSID] [PSK]",
            listOf(CommandPreset("Default portal", "startportal default"))))
        add(Command("evilportal", Category.PORTAL, "Set portal HTML via UART buffer.",
            "evilportal -c sethtmlstr",
            listOf(CommandPreset("Set HTML", "evilportal -c sethtmlstr"))))
        add(Command("stopportal", Category.PORTAL, "Stop Evil Portal.",
            "stopportal",
            listOf(CommandPreset("Stop", "stopportal"))))
        add(Command("listportals", Category.PORTAL, "List available portal files.",
            "listportals",
            listOf(CommandPreset("List", "listportals"))))

        // ─── Printer / Cast ──────────────────────────────────────────────────
        add(Command("powerprinter", Category.PRINTER, "Print text to a LAN printer (connect first).",
            "powerprinter <IP> <Text> <FontSize> <align:CM|TL|TR|BR|BL>",
            listOf(CommandPreset("Print", "powerprinter 192.168.1.10 Hello 24 CM"))))
        add(Command("dialconnect", Category.PRINTER, "Cast random YouTube video to smart TVs on LAN.",
            "dialconnect",
            listOf(CommandPreset("Cast", "dialconnect"))))
        add(Command("wol", Category.PRINTER, "Wake-on-LAN.",
            "wol <MAC|IP> [broadcast IP]",
            listOf(CommandPreset("Wake", "wol AA:BB:CC:DD:EE:FF"))))
        add(Command("govee", Category.PRINTER, "Control Govee smart bulbs on LAN.",
            "govee scan | govee <IP> on|off|brightness N|color RRGGBB",
            listOf(
                CommandPreset("Scan", "govee scan"),
                CommandPreset("On", "govee 192.168.1.50 on"),
                CommandPreset("Off", "govee 192.168.1.50 off"),
            )))

        // ─── Capture ─────────────────────────────────────────────────────────
        add(Command("capture", Category.CAPTURE, "Packet capture (SD/Flipper).",
            "capture [-probe|-beacon|-deauth|-raw|-wps|-pwn|-eapol|-ble|-skimmer|-wireshark|-wiresharkble|-stop] [-channel <n>]",
            listOf(
                CommandPreset("Probes", "capture -probe"),
                CommandPreset("Beacons", "capture -beacon"),
                CommandPreset("Deauth", "capture -deauth"),
                CommandPreset("Raw", "capture -raw"),
                CommandPreset("EAPOL", "capture -eapol"),
                CommandPreset("Pwnagotchi", "capture -pwn"),
                CommandPreset("BLE", "capture -ble"),
                CommandPreset("Wireshark stream", "capture -wireshark"),
                CommandPreset("List PCAPs", "capture -list"),
                CommandPreset("Stop", "capture -stop"),
            )))

        // ─── Attacks ─────────────────────────────────────────────────────────
        add(Command("dhcpstarve", Category.ATTACK, "DHCP starvation flood.",
            "dhcpstarve start [threads] | stop | display",
            listOf(
                CommandPreset("Start", "dhcpstarve start"),
                CommandPreset("Stop", "dhcpstarve stop"),
                CommandPreset("Display", "dhcpstarve display"),
            )))
        add(Command("saeflood", Category.ATTACK, "SAE handshake flood (C5/C6 only).",
            "saeflood <password>",
            listOf(CommandPreset("Flood <pwd>", "saeflood password"))))
        add(Command("stopsaeflood", Category.ATTACK, "Stop SAE flood.",
            "stopsaeflood",
            listOf(CommandPreset("Stop", "stopsaeflood"))))
        add(Command("saefloodhelp", Category.ATTACK, "Detailed SAE flood help.",
            "saefloodhelp",
            listOf(CommandPreset("Help", "saefloodhelp"))))

        // ─── Network Scanners ────────────────────────────────────────────────
        add(Command("scanports", Category.SCANNERS, "Port scan.",
            "scanports local | scanports <IP> [all | start-end]",
            listOf(
                CommandPreset("Local common", "scanports local"),
                CommandPreset("<IP> common", "scanports 192.168.1.1"),
                CommandPreset("<IP> all", "scanports 192.168.1.1 all"),
            )))
        add(Command("scanarp", Category.SCANNERS, "ARP scan.",
            "scanarp | scanarp monitor [seconds]",
            listOf(
                CommandPreset("Scan", "scanarp"),
                CommandPreset("Monitor 30s", "scanarp monitor 30"),
            )))
        add(Command("scanssh", Category.SCANNERS, "SSH banner scan.",
            "scanssh | scanssh <IP>",
            listOf(CommandPreset("Scan subnet", "scanssh"))))
        add(Command("netbiosscan", Category.SCANNERS, "NetBIOS name scan.",
            "netbiosscan | netbiosscan <IP> | netbiosscan subnet <a.b.c.>",
            listOf(CommandPreset("Scan subnet", "netbiosscan"))))
        add(Command("httpbannerscan", Category.SCANNERS, "HTTP/HTTPS server banner scan.",
            "httpbannerscan | httpbannerscan <IP> | httpbannerscan subnet <a.b.c.>",
            listOf(CommandPreset("Scan subnet", "httpbannerscan"))))
        add(Command("snmpprobe", Category.SCANNERS, "SNMP v1/v2c probing.",
            "snmpprobe | <IP> | subnet <a.b.c.> | walk <IP> [OID] | communities <c1,c2|file>",
            listOf(CommandPreset("Scan subnet", "snmpprobe"))))
        add(Command("scanlocal", Category.SCANNERS, "Discover local hosts (ARP) and identify them via NetBIOS, mDNS, SSDP and ICMP.",
            "scanlocal [stop]",
            listOf(
                CommandPreset("Scan", "scanlocal"),
                CommandPreset("Stop", "scanlocal stop"),
            )))
        add(Command("mdnssniff", Category.SCANNERS, "Passively sniff mDNS/LLMNR/SSDP/NetBIOS per host.",
            "mdnssniff <IP|all> | mdnssniff stop",
            listOf(
                CommandPreset("All", "mdnssniff all"),
                CommandPreset("Stop", "mdnssniff stop"),
            )))
        add(Command("flockscan", Category.SCANNERS, "Start Flock Safety camera detection.",
            "flockscan",
            listOf(CommandPreset("Start", "flockscan"))))
        add(Command("flocklist", Category.SCANNERS, "List detected Flock cameras.",
            "flocklist",
            listOf(CommandPreset("List", "flocklist"))))
        add(Command("flockstop", Category.SCANNERS, "Stop Flock detection.",
            "flockstop",
            listOf(CommandPreset("Stop", "flockstop"))))

        // ─── BadUSB (HID + DuckyScript) ──────────────────────────────────────
        // Requires CONFIG_HAS_BADUSB=y firmware build (S3 only). When any of
        // these commands run, TinyUSB takes the native USB-OTG peripheral
        // for HID -- stay on the UART bridge port for the companion to keep
        // serial comms. The dedicated Shell > BadUSB sub-tab wraps most of
        // this surface in a friendlier UI; the entries here are the raw
        // command-line equivalents for scripting from the Cmds tab.
        add(Command("badusb list", Category.BADUSB, "List DuckyScripts on /mnt/ghostesp/badusb/.",
            "badusb list",
            listOf(CommandPreset("List scripts", "badusb list"))))
        add(Command("badusb run", Category.BADUSB, "Run a DuckyScript file from the SD card, or the firmware's builtin.",
            "badusb run <filename|builtin>",
            listOf(
                CommandPreset("Run builtin", "badusb run builtin"),
                CommandPreset("Run demo.txt", "badusb run demo.txt"),
            )))
        add(Command("badusb exec", Category.BADUSB, "Execute an inline DuckyScript (next bytes, <size> long).",
            "badusb exec <size_bytes>",
            listOf(CommandPreset("Exec 256B script", "badusb exec 256"))))
        add(Command("badusb stop", Category.BADUSB, "Stop the running script / jiggler / keyboard / trackpad.",
            "badusb stop",
            listOf(CommandPreset("Stop", "badusb stop"))))
        add(Command("badusb type", Category.BADUSB, "Type ad-hoc text through the HID keyboard.",
            "badusb type <text>",
            listOf(CommandPreset("Type hello", "badusb type hello world"))))
        add(Command("badusb type_char", Category.BADUSB, "Type a single character (raw).",
            "badusb type_char <char>",
            listOf(CommandPreset("Type A", "badusb type_char A"))))
        add(Command("badusb keysend", Category.BADUSB, "Send a HID keycode with modifier mask.",
            "badusb keysend <modifier_mask> <keycode>",
            listOf(
                CommandPreset("Enter key", "badusb keysend 0 40"),
                CommandPreset("Win+R", "badusb keysend 8 21"),
                CommandPreset("Ctrl+Alt+Del", "badusb keysend 5 76"),
            )))
        add(Command("badusb jiggle_start", Category.BADUSB, "Start the mouse jiggler (defeats idle timeout).",
            "badusb jiggle_start",
            listOf(CommandPreset("Start jiggler", "badusb jiggle_start"))))
        add(Command("badusb jiggle_stop", Category.BADUSB, "Stop the mouse jiggler.",
            "badusb jiggle_stop",
            listOf(CommandPreset("Stop jiggler", "badusb jiggle_stop"))))
        add(Command("badusb keyboard_start", Category.BADUSB, "Bring up the HID keyboard interface.",
            "badusb keyboard_start",
            listOf(CommandPreset("Keyboard on", "badusb keyboard_start"))))
        add(Command("badusb keyboard_stop", Category.BADUSB, "Tear down the HID keyboard interface.",
            "badusb keyboard_stop",
            listOf(CommandPreset("Keyboard off", "badusb keyboard_stop"))))
        add(Command("badusb trackpad_start", Category.BADUSB, "Bring up the HID mouse interface.",
            "badusb trackpad_start",
            listOf(CommandPreset("Trackpad on", "badusb trackpad_start"))))
        add(Command("badusb trackpad_stop", Category.BADUSB, "Tear down the HID mouse interface.",
            "badusb trackpad_stop",
            listOf(CommandPreset("Trackpad off", "badusb trackpad_stop"))))
        add(Command("badusb trackpad_move", Category.BADUSB, "Relative mouse move (signed int8 deltas).",
            "badusb trackpad_move <dx> <dy>",
            listOf(
                CommandPreset("Right 10", "badusb trackpad_move 10 0"),
                CommandPreset("Down 10", "badusb trackpad_move 0 10"),
            )))
        add(Command("badusb trackpad_button", Category.BADUSB, "Set mouse button bitmask: 1=left, 2=right, 4=middle.",
            "badusb trackpad_button <mask>",
            listOf(
                CommandPreset("Left click", "badusb trackpad_button 1"),
                CommandPreset("Right click", "badusb trackpad_button 2"),
                CommandPreset("Release", "badusb trackpad_button 0"),
            )))
        add(Command("badusb trackpad_wheel", Category.BADUSB, "Scroll wheel delta (signed int8).",
            "badusb trackpad_wheel <delta>",
            listOf(
                CommandPreset("Scroll up", "badusb trackpad_wheel 5"),
                CommandPreset("Scroll down", "badusb trackpad_wheel -5"),
            )))
        add(Command("badusb set_vid", Category.BADUSB, "Spoof the USB Vendor ID (hex, takes effect on next session).",
            "badusb set_vid <hex>",
            listOf(
                CommandPreset("Logitech 046D", "badusb set_vid 046D"),
                CommandPreset("Microsoft 045E", "badusb set_vid 045E"),
            )))
        add(Command("badusb set_pid", Category.BADUSB, "Spoof the USB Product ID (hex).",
            "badusb set_pid <hex>",
            listOf(CommandPreset("Logitech kbd C31C", "badusb set_pid C31C"))))
        add(Command("badusb set_mfr", Category.BADUSB, "Spoof the Manufacturer string.",
            "badusb set_mfr <text>",
            listOf(CommandPreset("Logitech", "badusb set_mfr Logitech"))))
        add(Command("badusb set_prod", Category.BADUSB, "Spoof the Product string.",
            "badusb set_prod <text>",
            listOf(CommandPreset("USB Keyboard", "badusb set_prod USB Keyboard"))))
        add(Command("badusb set_rand", Category.BADUSB, "Randomize VID/PID/strings on each run (1=on, 0=off).",
            "badusb set_rand <0|1>",
            listOf(
                CommandPreset("Randomize on", "badusb set_rand 1"),
                CommandPreset("Randomize off", "badusb set_rand 0"),
            )))
        add(Command("badusb set_layout", Category.BADUSB, "Keyboard layout: 0=US, 1=UK, 2=DE, 3=FR, 4=ES.",
            "badusb set_layout <0-4>",
            listOf(
                CommandPreset("US layout", "badusb set_layout 0"),
                CommandPreset("UK layout", "badusb set_layout 1"),
                CommandPreset("DE layout", "badusb set_layout 2"),
            )))

        // ─── Shell / System ──────────────────────────────────────────────────
        add(Command("help", Category.SHELL, "Display help.",
            "help [category]",
            listOf(
                CommandPreset("Help", "help"),
                CommandPreset("Wi-Fi help", "help wifi"),
                CommandPreset("BLE help", "help ble"),
            )))
        add(Command("version", Category.SHELL, "Firmware, build, git, IDF versions.",
            "version",
            listOf(CommandPreset("Version", "version"))))
        add(Command("chipinfo", Category.SHELL, "Chip information.",
            "chipinfo",
            listOf(CommandPreset("Chip info", "chipinfo"))))
        add(Command("devices", Category.SHELL, "List enabled hardware devices.",
            "devices",
            listOf(CommandPreset("Devices", "devices"))))
        add(Command("ifconfig", Category.SHELL, "STA, AP and Ethernet interfaces.",
            "ifconfig",
            listOf(CommandPreset("ifconfig", "ifconfig"))))
        add(Command("ping", Category.SHELL, "ICMP echo requests.",
            "ping <host> [count]",
            listOf(CommandPreset("Ping 1.1.1.1", "ping 1.1.1.1 4"))))
        add(Command("uptime", Category.SHELL, "Device uptime.",
            "uptime",
            listOf(CommandPreset("Uptime", "uptime"))))
        add(Command("date", Category.SHELL, "Current time.",
            "date",
            listOf(CommandPreset("Date", "date"))))
        add(Command("status", Category.SHELL, "System summary.",
            "status",
            listOf(CommandPreset("Status", "status"))))
        add(Command("ps", Category.SHELL, "FreeRTOS task info.",
            "ps",
            listOf(CommandPreset("ps", "ps"))))
        add(Command("top", Category.SHELL, "FreeRTOS task info (top).",
            "top",
            listOf(CommandPreset("top", "top"))))
        add(Command("df", Category.SHELL, "/mnt filesystem usage.",
            "df",
            listOf(CommandPreset("df", "df"))))
        add(Command("macaddr", Category.SHELL, "Show MAC.",
            "macaddr",
            listOf(CommandPreset("MAC", "macaddr"))))
        add(Command("uuid", Category.SHELL, "Show device UUID.",
            "uuid",
            listOf(CommandPreset("UUID", "uuid"))))
        add(Command("history", Category.SHELL, "Command history.",
            "history [-c]",
            listOf(
                CommandPreset("Show", "history"),
                CommandPreset("Clear", "history -c"),
            )))
        add(Command("clear", Category.SHELL, "Clear ANSI terminal.",
            "clear",
            listOf(CommandPreset("Clear", "clear"))))
        add(Command("loglevel", Category.SHELL, "Change ESP-IDF log level.",
            "loglevel [none|error|warn|info|debug|verbose]",
            listOf(
                CommandPreset("Info", "loglevel info"),
                CommandPreset("Debug", "loglevel debug"),
                CommandPreset("Warn", "loglevel warn"),
            )))
        add(Command("settings", Category.SHELL, "Manage NVS stored settings.",
            "settings <list|get|set|reset|help>",
            listOf(
                CommandPreset("List", "settings list"),
                CommandPreset("Reset", "settings reset"),
            )))
        add(Command("coredump", Category.SHELL, "Read or clear flash coredump.",
            "coredump [dump|erase]",
            listOf(
                CommandPreset("Summary", "coredump"),
                CommandPreset("Dump", "coredump dump"),
                CommandPreset("Erase", "coredump erase"),
            )))
        add(Command("echo", Category.SHELL, "Print text; supports \\n and \\t escapes.",
            "echo <text>",
            listOf(CommandPreset("Hello", "echo hello"))))
        add(Command("whoami", Category.SHELL, "Show device identity.",
            "whoami",
            listOf(CommandPreset("Who", "whoami"))))
        add(Command("hostname", Category.SHELL, "View or set the prompt hostname.",
            "hostname [name]",
            listOf(CommandPreset("Show", "hostname"))))
        add(Command("banner", Category.SHELL, "Control the boot banner.",
            "banner [on|off|status]",
            listOf(
                CommandPreset("Status", "banner status"),
                CommandPreset("On", "banner on"),
                CommandPreset("Off", "banner off"),
            )))
        add(Command("color", Category.SHELL, "Set USB prompt color (aliased as cli_color).",
            "color [name|0-255|off]",
            listOf(
                CommandPreset("Off", "color off"),
                CommandPreset("Cyan", "color cyan"),
                CommandPreset("Magenta", "color magenta"),
            )))
        add(Command("alias", Category.SHELL, "Create a persistent command shortcut.",
            "alias [name command]",
            listOf(CommandPreset("List", "alias"))))
        add(Command("unalias", Category.SHELL, "Remove command shortcut(s).",
            "unalias <name|all>",
            listOf(CommandPreset("Clear all", "unalias all"))))
        add(Command("env", Category.SHELL, "View persistent shell variables.",
            "env",
            listOf(CommandPreset("List", "env"))))
        add(Command("export", Category.SHELL, "Persist a shell variable.",
            "export NAME=value",
            listOf(CommandPreset("Help", "export"))))
        add(Command("watch", Category.SHELL, "Repeat a command on an interval; `watch stop` ends it.",
            "watch <seconds> <command> | watch stop",
            listOf(
                CommandPreset("Stop", "watch stop"),
                CommandPreset("Every 5s status", "watch 5 status"),
            )))
        add(Command("tail", Category.SHELL, "Print the end of an SD file.",
            "tail <file> [lines]",
            listOf(CommandPreset("Help", "tail"))))
        add(Command("grep", Category.SHELL, "Filter an SD file.",
            "grep <pattern> <file>",
            listOf(CommandPreset("Help", "grep"))))
        add(Command("source", Category.SHELL, "Run CLI commands from an SD file.",
            "source <file>",
            listOf(CommandPreset("Help", "source"))))
        add(Command("tee", Category.SHELL, "Append text to an SD file and echo it.",
            "tee <file> <text>",
            listOf(CommandPreset("Help", "tee"))))

        // ─── Misc ────────────────────────────────────────────────────────────
        add(Command("script", Category.MISC, "List/launch/stop GhostScripts on SD.",
            "script list | run <idx> | status | stop",
            listOf(
                CommandPreset("List", "script list"),
                CommandPreset("Status", "script status"),
                CommandPreset("Stop", "script stop"),
            )))
        add(Command("irpin", Category.MISC, "Show or override IR TX/RX pins.",
            "irpin | irpin tx|rx <pin|-1>",
            listOf(CommandPreset("Show", "irpin"))))
        add(Command("timezone", Category.MISC, "Set display timezone.",
            "timezone <TZ_STRING>",
            listOf(CommandPreset("UTC", "timezone UTC0"))))
        add(Command("clockstyle", Category.MISC, "Clock view style.",
            "clockstyle [digital|analog|segment|toggle|status]",
            listOf(
                CommandPreset("Digital", "clockstyle digital"),
                CommandPreset("Analog", "clockstyle analog"),
                CommandPreset("Segment", "clockstyle segment"),
            )))
        add(Command("statusbarclock", Category.MISC, "Status bar clock.",
            "statusbarclock [on|off|toggle|status]",
            listOf(
                CommandPreset("On", "statusbarclock on"),
                CommandPreset("Off", "statusbarclock off"),
            )))
        add(Command("statusidle", Category.MISC, "Status-OLED idle animation picker.",
            "statusidle [list|set <life|ghost|starfield|hud|matrix|ghosts|spiral|leaves|bouncing|0..8>]",
            listOf(
                CommandPreset("List", "statusidle list"),
                CommandPreset("Life", "statusidle set life"),
                CommandPreset("Ghosts", "statusidle set ghosts"),
                CommandPreset("Matrix", "statusidle set matrix"),
            )))
        add(Command("webauth", Category.MISC, "Web authentication.",
            "webauth [on|off|toggle|status]",
            listOf(
                CommandPreset("On", "webauth on"),
                CommandPreset("Off", "webauth off"),
                CommandPreset("Status", "webauth status"),
            )))
        add(Command("privacy", Category.MISC, "Redact SSIDs/MACs on screen.",
            "privacy [on|off|toggle|status]",
            listOf(
                CommandPreset("On", "privacy on"),
                CommandPreset("Off", "privacy off"),
            )))
    }

    val byCategory: Map<Category, List<Command>> = all.groupBy { it.category }
}
