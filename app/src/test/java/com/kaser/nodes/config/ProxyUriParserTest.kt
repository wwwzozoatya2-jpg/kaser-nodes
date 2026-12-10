package com.kaser.nodes.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the shapes that real feeds publish, including the messy ones. */
class ProxyUriParserTest {
	@Test
	fun `vless reality config keeps its key and flow`() {
		val node =
			ProxyUriParser.parseLine(
				"vless://48ff2b70-e180-582f-8866-d9a2edeed5f5@62.210.91.2:23576/?type=tcp&encryption=none" +
					"&flow=xtls-rprx-vision&sni=fuck.rkn&fp=chrome&security=reality" +
					"&pbk=1y5h2FGWKXTJ9xLPCqPo6Mw7RxoZzh6fGkEQKNxpZ3s&sid=01#France%20-%20Paris",
			)
		assertNotNull(node)
		requireNotNull(node)
		assertEquals(Protocol.VLESS, node.protocol)
		assertEquals("62.210.91.2", node.server)
		assertEquals(23576, node.port)
		assertEquals("France - Paris", node.name)
		assertEquals("vless", node.clash["type"])
		assertEquals(true, node.clash["tls"])
		assertEquals("xtls-rprx-vision", node.clash["flow"])
		val reality = node.clash["reality-opts"] as Map<*, *>
		assertEquals("1y5h2FGWKXTJ9xLPCqPo6Mw7RxoZzh6fGkEQKNxpZ3s", reality["public-key"])
	}

	@Test
	fun `vless without a reality key is refused`() {
		assertNull(
			ProxyUriParser.parseLine(
				"vless://58987bc3-028e-4744-be7a-6473f11ba99a@18.223.239.97:8072?security=reality&type=tcp#broken",
			),
		)
	}

	@Test
	fun `vmess base64 json is decoded`() {
		val payload =
			"eyJ2IjoiMiIsInBzIjoiVVMgV2FzaGluZ3RvbiIsImFkZCI6IjM4LjEwNy4yMjYuNSIsInBvcnQiOiIxMjcwIiwi" +
				"aWQiOiI1YzA0MGYxZC00NWRiLTQzYmQtOGQ0Ni1lNDk1MGU0MzM3MzUiLCJhaWQiOiIwIiwic2N5IjoiYXV0byIs" +
				"Im5ldCI6InRjcCIsInRscyI6InRscyIsInNuaSI6IiIsImFscG4iOiIifQ=="
		val node = ProxyUriParser.parseLine("vmess://$payload")
		assertNotNull(node)
		requireNotNull(node)
		assertEquals(Protocol.VMESS, node.protocol)
		assertEquals("38.107.226.5", node.server)
		assertEquals(1270, node.port)
		assertEquals("US Washington", node.name)
		assertEquals("vmess", node.clash["type"])
		assertEquals(true, node.clash["tls"])
	}

	@Test
	fun `shadowsocks handles both the base64 and the plain form`() {
		val base64Form =
			ProxyUriParser.parseLine("ss://cmM0LW1kNToxNGZGUHJiZXpFM0hEWnpzTU9yNg==@107.155.57.11:8080#San%20Jose")
		assertNotNull(base64Form)
		requireNotNull(base64Form)
		assertEquals("rc4-md5", base64Form.clash["cipher"])
		assertEquals("14fFPrbezE3HDZzsMOr6", base64Form.clash["password"])
		assertEquals("San Jose", base64Form.name)

		val plainForm =
			ProxyUriParser.parseLine(
				"ss://2022-blake3-aes-256-gcm:Bz8UfpIg1mfq1NKzWJHCqMJKnir%2BXnFlmg66uhQwadg%3D@206.1.103.22:443#Tokyo",
			)
		assertNotNull(plainForm)
		requireNotNull(plainForm)
		assertEquals("2022-blake3-aes-256-gcm", plainForm.clash["cipher"])
		assertTrue((plainForm.clash["password"] as String).contains("+"))
	}

	@Test
	fun `trojan websocket transport is mapped`() {
		val node =
			ProxyUriParser.parseLine(
				"trojan://blue2024@154.197.75.32:443?security=tls&sni=b.promote.icu&type=ws&host=tb.promote.icu" +
					"&path=%2F%3Fed#Seychelles",
			)
		assertNotNull(node)
		requireNotNull(node)
		assertEquals(Protocol.TROJAN, node.protocol)
		assertEquals("ws", node.clash["network"])
		val ws = node.clash["ws-opts"] as Map<*, *>
		assertEquals("/?ed", ws["path"])
	}

	@Test
	fun `unknown protocols stay copyable but are not connectable`() {
		val node = ProxyUriParser.parseLine("hysteria://1.2.3.4:443?auth=secret#legacy")
		assertNotNull(node)
		requireNotNull(node)
		assertEquals(Protocol.OTHER, node.protocol)
		assertTrue(!node.connectable)
		assertEquals("1.2.3.4", node.server)
	}

	@Test
	fun `junk lines are dropped instead of throwing`() {
		assertNull(ProxyUriParser.parseLine("not a config"))
		assertNull(ProxyUriParser.parseLine("vless://@1.2.3.4:443#missing-uuid"))
		assertNull(ProxyUriParser.parseLine("vless://uuid@1.2.3.4:99999#bad-port"))
	}

	@Test
	fun `duplicate names get unique engine names`() {
		val lines =
			listOf(
				"trojan://a@1.2.3.4:443#Same",
				"trojan://b@1.2.3.5:443#Same",
				"trojan://c@1.2.3.6:443#Same",
			)
		val nodes = ProxyUriParser.parseAll(lines).nodes
		val built = ClashConfigBuilder.build(nodes)
		assertEquals(3, built.names.size)
		assertEquals(3, built.names.toSet().size)
		assertTrue(built.yaml.contains("proxy-groups:"))
		assertTrue(built.yaml.contains("MATCH,Kaser Nodes"))
	}
}
