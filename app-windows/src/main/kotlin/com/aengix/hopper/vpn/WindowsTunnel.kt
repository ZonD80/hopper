package com.aengix.hopper.vpn

import com.aengix.hopper.data.ProfileStore
import com.aengix.hopper.model.HopConstants
import com.aengix.hopper.model.HopNodeProfile
import com.aengix.hopper.model.TunnelConnectContext
import com.aengix.hopper.ssh.SSHHopConnector
import com.aengix.hopper.ssh.SSHHopSession
import com.aengix.hopper.tunnel.IPTunnelAssignClient
import com.aengix.hopper.tunnel.IPTunnelEngine
import com.aengix.hopper.util.IPv4Only
import com.aengix.hopper.util.TunnelLog
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.io.InputStream
import java.io.OutputStream

private const val ADAPTER_NAME = "Hopper"
private const val SESSION_CAPACITY = 0x400000
private const val ERROR_NO_MORE_ITEMS = 259

private interface WintunApi : StdCallLibrary {
    fun WintunCreateAdapter(name: WString, tunnelType: WString, requestedGuid: Pointer?): Pointer?
    fun WintunOpenAdapter(name: WString): Pointer?
    fun WintunCloseAdapter(adapter: Pointer)
    fun WintunStartSession(adapter: Pointer, capacity: Int): Pointer?
    fun WintunEndSession(session: Pointer)
    fun WintunGetReadWaitEvent(session: Pointer): Pointer?
    fun WintunReceivePacket(session: Pointer, packetSize: IntByReference): Pointer?
    fun WintunReleaseReceivePacket(session: Pointer, packet: Pointer)
    fun WintunAllocateSendPacket(session: Pointer, packetSize: Int): Pointer?
    fun WintunSendPacket(session: Pointer, packet: Pointer)
}

private object Wintun {
    val api: WintunApi by lazy {
        val dir = extractDll()
        System.setProperty("jna.library.path", dir.absolutePath)
        Native.load("wintun", WintunApi::class.java) as WintunApi
    }

    private fun extractDll(): File {
        val arch = when (val osArch = System.getProperty("os.arch").lowercase()) {
            "amd64", "x86_64" -> "amd64"
            "aarch64", "arm64" -> "arm64"
            else -> error("Unsupported Windows architecture: $osArch")
        }
        val resource = "wintun/$arch/wintun.dll"
        val stream = Wintun::class.java.classLoader.getResourceAsStream(resource)
            ?: error("Missing $resource in the app.")
        val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("java.io.tmpdir")
        val dir = File(base, "Hopper").apply { mkdirs() }
        val dll = File(dir, "wintun.dll")
        stream.use { input -> dll.outputStream().use { input.copyTo(it) } }
        return dir
    }
}

object WindowsElevation {
    fun isWindows(): Boolean =
        System.getProperty("os.name").lowercase().contains("windows")

    fun isAdmin(): Boolean {
        if (!isWindows()) return false
        return runCatching {
            val process = ProcessBuilder("net", "session")
                .redirectErrorStream(true)
                .start()
            process.inputStream.readBytes()
            process.waitFor() == 0
        }.getOrDefault(false)
    }

    fun relaunchElevated() {
        Thread {
            val elevated = runCatching { launchElevated() }.getOrDefault(false)
            if (elevated) System.exit(0)
        }.apply {
            isDaemon = true
            name = "hopper-elevate"
            start()
        }
    }

    private fun launchElevated(): Boolean {
        val info = ProcessHandle.current().info()
        val command = info.command().orElse(null) ?: return false
        val args = info.arguments().orElse(null)
        val exe = command.replace("'", "''")
        val argList = args?.joinToString(",") { "'" + it.replace("'", "''") + "'" }.orEmpty()
        val script = if (argList.isEmpty()) {
            "Start-Process -FilePath '$exe' -Verb RunAs"
        } else {
            "Start-Process -FilePath '$exe' -ArgumentList @($argList) -Verb RunAs"
        }
        val process = ProcessBuilder("powershell.exe", "-NoProfile", "-Command", script)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        if (code != 0) {
            TunnelLog.error("Elevation failed: ${output.trim()}")
            return false
        }
        return true
    }
}

object WindowsTunnel {
    private val lock = Any()
    private var adapter: Pointer? = null
    private var session: Pointer? = null
    private var engine: IPTunnelEngine? = null
    private var sshSession: SSHHopSession? = null
    private var routes = mutableListOf<Pair<String, String>>()

    fun start(hop: HopNodeProfile, context: TunnelConnectContext) {
        synchronized(lock) {
            check(WindowsElevation.isWindows()) { "The VPN tunnel runs on Windows." }
            check(WindowsElevation.isAdmin()) {
                "Connect needs administrator rights to create the VPN adapter. Restart Hopper as administrator."
            }
            stopLocked()
            VpnStatusBus.update(VpnStatus.Connecting)
            var started = false
            try {
                bringUp(hop, context)
                started = true
                VpnStatusBus.update(VpnStatus.Connected)
            } finally {
                if (!started) {
                    stopLocked()
                    VpnStatusBus.update(VpnStatus.Disconnected)
                }
            }
        }
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
        VpnStatusBus.update(VpnStatus.Disconnected)
    }

    private fun bringUp(hop: HopNodeProfile, context: TunnelConnectContext) {
        val physical = defaultIpv4Route()
        TunnelLog.info("Physical default route via ${physical.gateway} if=${physical.interfaceIndex}")

        TunnelLog.info("SSH entry ${hop.trimmedUser}@${hop.trimmedHost}:${hop.port} chain=${context.chainId}")
        val ssh = SSHHopConnector.connect(entry = hop, hopperPort = context.hopperPort)
        sshSession = ssh

        TunnelLog.info("Requesting overlay IP assignment")
        val clientIp = IPTunnelAssignClient.performAssign(
            stream = ssh.chainStream,
            deviceId = context.deviceId,
            chainId = context.chainId,
        )
        TunnelLog.info("Assigned client overlay IP: $clientIp")

        val opened = openSession()
        adapter = opened.first
        session = opened.second

        val ifIndex = waitForInterfaceIndex(ADAPTER_NAME)
        configureInterface(clientIp, ifIndex)

        val entryIp = IPv4Only.resolveHost(hop.trimmedHost)
        addRoute(entryIp, "255.255.255.255", physical.gateway, physical.interfaceIndex)
        TunnelLog.info("Entry hop kept on the physical network: $entryIp")
        runCatching {
            addRoute("224.0.0.0", "240.0.0.0", physical.gateway, physical.interfaceIndex)
        }.onFailure {
            TunnelLog.info("Multicast bypass skipped: ${it.message}")
        }

        addTunnelRoute("0.0.0.0", "128.0.0.0", ifIndex, clientIp)
        addTunnelRoute("128.0.0.0", "128.0.0.0", ifIndex, clientIp)
        allowFirewall()

        Thread.sleep(500)

        val input = WintunInputStream(opened.second)
        val output = WintunOutputStream(opened.second)
        val running = IPTunnelEngine(ssh.chainStream, input, output, dropNonIPv4 = false)
        running.onFailure = { message ->
            Thread {
                ProfileStore.saveLastTunnelError(message)
                TunnelLog.error(message)
                stop()
                VpnStatusBus.update(VpnStatus.Disconnected, message)
            }.apply {
                isDaemon = true
                name = "hopper-tunnel-failure"
                start()
            }
        }
        engine = running
        running.start()
        TunnelLog.info("L3 iptunnel engine running")
    }

    private fun openSession(): Pair<Pointer, Pointer> {
        val existing = Wintun.api.WintunOpenAdapter(WString(ADAPTER_NAME))
        if (existing != null) {
            val reused = Wintun.api.WintunStartSession(existing, SESSION_CAPACITY)
            if (reused != null) return existing to reused
            TunnelLog.info("Existing Hopper adapter could not start a session; recreating it")
            runCatching { Wintun.api.WintunCloseAdapter(existing) }
        }
        val created = Wintun.api.WintunCreateAdapter(WString(ADAPTER_NAME), WString("Hopper"), null)
            ?: error("Could not create the Hopper VPN adapter (Win32 ${Native.getLastError()}). Run Hopper as administrator.")
        val started = Wintun.api.WintunStartSession(created, SESSION_CAPACITY)
        if (started != null) return created to started
        val error = Native.getLastError()
        runCatching { Wintun.api.WintunCloseAdapter(created) }
        error("Could not start the Hopper VPN session (Win32 $error).")
    }

    private fun configureInterface(clientIp: String, ifIndex: Int) {
        val mask = ipv4Mask(HopConstants.TUNNEL_IPV4_MASK_BITS)
        run(
            "netsh", "interface", "ipv4", "set", "address",
            "name=$ADAPTER_NAME", "source=static", "address=$clientIp", "mask=$mask",
        )
        runQuiet(
            "netsh", "interface", "ipv4", "set", "interface",
            ADAPTER_NAME, "metric=1",
        )
        runQuiet(
            "netsh", "interface", "ipv4", "set", "subinterface",
            ADAPTER_NAME, "mtu=${HopConstants.TUNNEL_MTU}", "store=active",
        )
        run(
            "netsh", "interface", "ipv4", "set", "dnsservers",
            "name=$ADAPTER_NAME", "source=static", "address=1.1.1.1", "validate=no", "register=primary",
        )
        runQuiet(
            "netsh", "interface", "ipv4", "add", "dnsservers",
            "name=$ADAPTER_NAME", "address=8.8.8.8", "index=2", "validate=no",
        )
        TunnelLog.info("Hopper adapter if=$ifIndex address $clientIp/$mask")
    }

    private fun addTunnelRoute(destination: String, mask: String, ifIndex: Int, clientIp: String) {
        try {
            addRoute(destination, mask, "0.0.0.0", ifIndex)
        } catch (error: Exception) {
            TunnelLog.info("On-link route $destination/$mask failed (${error.message}); retrying via $clientIp")
            addRoute(destination, mask, clientIp, ifIndex)
        }
    }

    private fun addRoute(destination: String, mask: String, gateway: String, ifIndex: Int) {
        run(
            "route", "ADD", destination, "MASK", mask, gateway,
            "METRIC", "1", "IF", ifIndex.toString(),
        )
        routes += destination to mask
    }

    private fun allowFirewall() {
        val script = """
            Remove-NetFirewallRule -DisplayName 'Hopper Tunnel In' -ErrorAction SilentlyContinue
            Remove-NetFirewallRule -DisplayName 'Hopper Tunnel Out' -ErrorAction SilentlyContinue
            New-NetFirewallRule -DisplayName 'Hopper Tunnel In' -Direction Inbound -InterfaceAlias '$ADAPTER_NAME' -Action Allow -Profile Any | Out-Null
            New-NetFirewallRule -DisplayName 'Hopper Tunnel Out' -Direction Outbound -InterfaceAlias '$ADAPTER_NAME' -Action Allow -Profile Any | Out-Null
        """.trimIndent()
        runQuiet("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
    }

    private fun stopLocked() {
        engine?.stop()
        engine = null

        session?.let { runCatching { Wintun.api.WintunEndSession(it) } }
        session = null
        adapter?.let { runCatching { Wintun.api.WintunCloseAdapter(it) } }
        adapter = null

        for ((destination, mask) in routes.asReversed()) {
            runQuiet("route", "DELETE", destination, "MASK", mask)
        }
        routes = mutableListOf()
        runQuiet(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
            "Remove-NetFirewallRule -DisplayName 'Hopper Tunnel In' -ErrorAction SilentlyContinue; " +
                "Remove-NetFirewallRule -DisplayName 'Hopper Tunnel Out' -ErrorAction SilentlyContinue",
        )

        val ssh = sshSession
        sshSession = null
        ssh?.chainStream?.close()
        runCatching { ssh?.client?.disconnect() }
    }

    private data class PhysicalRoute(val gateway: String, val interfaceIndex: Int)

    private fun defaultIpv4Route(): PhysicalRoute {
        val script = """
            ${'$'}r = Get-NetRoute -DestinationPrefix '0.0.0.0/0' -AddressFamily IPv4 |
              Sort-Object RouteMetric, InterfaceMetric |
              Select-Object -First 1
            if (${'$'}null -eq ${'$'}r) { exit 2 }
            '{0}|{1}' -f ${'$'}r.NextHop, ${'$'}r.InterfaceIndex
        """.trimIndent()
        val output = run("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
        val line = output.lineSequence().map { it.trim() }.lastOrNull { '|' in it }
            ?: error("Could not find the current IPv4 gateway, so the VPN would cut off its own SSH session.")
        val parts = line.split('|')
        if (parts.size != 2) error("Unexpected gateway output: $line")
        val gateway = parts[0].trim()
        val index = parts[1].trim().toIntOrNull()
            ?: error("Unexpected gateway interface: $line")
        if (gateway.isBlank() || gateway == "0.0.0.0") {
            error("Could not find the current IPv4 gateway, so the VPN would cut off its own SSH session.")
        }
        return PhysicalRoute(gateway, index)
    }

    private fun waitForInterfaceIndex(name: String): Int {
        val script = "(Get-NetAdapter -Name '$name' -ErrorAction Stop).ifIndex"
        repeat(20) {
            val output = runCatching {
                run("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
            }.getOrNull()
            val index = output?.lineSequence()?.mapNotNull { it.trim().toIntOrNull() }?.lastOrNull()
            if (index != null) return index
            Thread.sleep(250)
        }
        error("The Hopper VPN adapter did not appear.")
    }

    private fun ipv4Mask(bits: Int): String {
        val value = if (bits <= 0) 0 else (-1 shl (32 - bits))
        return "${(value ushr 24) and 0xff}.${(value ushr 16) and 0xff}." +
            "${(value ushr 8) and 0xff}.${value and 0xff}"
    }

    private fun run(vararg command: String): String {
        val process = ProcessBuilder(*command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val code = process.waitFor()
        if (code != 0) {
            throw IllegalStateException("${command.joinToString(" ")} failed ($code): ${output.trim()}")
        }
        return output
    }

    private fun runQuiet(vararg command: String) {
        runCatching { run(*command) }.onFailure { TunnelLog.info(it.message ?: "command failed") }
    }
}

private class WintunInputStream(private val session: Pointer) : InputStream() {
    private val packetSize = IntByReference()

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len <= 0) return 0
        while (!Thread.currentThread().isInterrupted) {
            val packet = Wintun.api.WintunReceivePacket(session, packetSize)
            if (packet == null) {
                val err = Native.getLastError()
                if (err != 0 && err != ERROR_NO_MORE_ITEMS) return -1
                val event = Wintun.api.WintunGetReadWaitEvent(session) ?: return -1
                Kernel32.INSTANCE.WaitForSingleObject(WinNT.HANDLE(event), 250)
                continue
            }
            val size = packetSize.value
            val copy = minOf(size, len)
            packet.read(0, b, off, copy)
            Wintun.api.WintunReleaseReceivePacket(session, packet)
            return copy
        }
        return -1
    }
}

private class WintunOutputStream(private val session: Pointer) : OutputStream() {
    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        val packet = Wintun.api.WintunAllocateSendPacket(session, len)
            ?: error("Wintun could not allocate a send packet (Win32 ${Native.getLastError()}).")
        packet.write(0, b, off, len)
        Wintun.api.WintunSendPacket(session, packet)
    }
}
