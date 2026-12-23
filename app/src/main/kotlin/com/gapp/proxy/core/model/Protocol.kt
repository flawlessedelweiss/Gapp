package com.gapp.proxy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Protocol { VLESS, VMESS, TROJAN, SHADOWSOCKS }

@Serializable
enum class TransportType { RAW, WS, GRPC, XHTTP }

@Serializable
enum class SecurityType { NONE, TLS, REALITY }
