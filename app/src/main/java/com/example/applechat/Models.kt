package com.example.applechat

data class ModelConfig(
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini",
    val systemPrompt: String = "",
    val temperature: Double = 0.7
)

data class Message(
    val id: String = java.util.UUID.randomUUID().toString(),
    val role: String,           // "user" | "assistant"
    val content: String,
    val ts: Long = System.currentTimeMillis(),
    val sender: Int = 0,        // 发送者编号：0=本地 AI 消息，无服务器身份
    val recalled: Boolean = false,  // 已撤回
    val burned: Boolean = false,    // 阅后即焚：到期已抹除原文，显示红色占位气泡
    val expireAt: Long = 0,     // 阅后即焚到期时间戳（Unix 秒，0=不焚烧），用于本地实时焚烧
    val sAvatar: String = "",   // 发送者头像（群聊按消息显示个人头像）
    val sNick: String = "",     // 发送者昵称
    val anon: Boolean = false,  // 匿名消息：不可查看资料
    val sealed: String = "",    // E2E 匿名身份密文：本人用本地密钥解密识别自己发的匿名消息
    val quotedId: Int = 0,      // 引用消息 id（0=未引用）
    val quotedNick: String = "",// 被引用者昵称
    val quotedContent: String = ""  // 被引用内容摘要
)

data class Conversation(
    val id: String = java.util.UUID.randomUUID().toString(),
    var title: String,
    val messages: MutableList<Message> = mutableListOf(),
    var updatedAt: Long = System.currentTimeMillis()
)
