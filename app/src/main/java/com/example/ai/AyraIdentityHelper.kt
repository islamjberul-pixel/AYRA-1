package com.example.ai

sealed interface IdentityResolution {
    data class ReplyOnly(val reply: String) : IdentityResolution
    data class ContactDeveloperWhatsApp(val reply: String, val whatsappNumber: String) : IdentityResolution
}

object AyraIdentityHelper {
    const val DEVELOPER_NAME = "শাহী"
    const val DEVELOPER_WHATSAPP_LOCAL = "01796103936"
    const val DEVELOPER_WHATSAPP_E164 = "+8801796103936"

    fun matchIdentityOrDeveloperQuery(rawInput: String): IdentityResolution? {
        val lower = rawInput.lowercase().trim()
        if (lower.isBlank()) return null

        // Contact Developer WhatsApp request
        val wantsContact = ("যোগাযোগ" in lower || "contact" in lower || "whatsapp" in lower || "হোয়াটসঅ্যাপ" in lower || "হোয়াটসঅ্যাপ" in lower || "মেসেজ" in lower || "message" in lower) &&
            ("developer" in lower || "ডেভেলপার" in lower || "নির্মাতা" in lower || "শাহী" in lower || "shahi" in lower)
        if (wantsContact && "কে" !in lower && "who" !in lower) {
            return IdentityResolution.ContactDeveloperWhatsApp(
                reply = "ঠিক আছে, ডেভেলপার শাহীর সাথে যোগাযোগ করার জন্য হোয়াটসঅ্যাপ চ্যাট প্রস্তুত করছি ($DEVELOPER_WHATSAPP_LOCAL)।",
                whatsappNumber = DEVELOPER_WHATSAPP_E164
            )
        }

        // Question: "তোমাকে কীভাবে তৈরি করা হয়েছে?" / "How were you built?"
        val asksHowBuilt = (("কীভাবে" in lower || "কিভাবে" in lower || "কোন প্রযুক্তি" in lower || "how" in lower || "which model" in lower || "what api" in lower || "source code" in lower) &&
            ("তৈরি" in lower || "বানানো" in lower || "বানিয়েছে" in lower || "বানায়েছে" in lower || "built" in lower || "made" in lower || "created" in lower || "develop" in lower))
        if (asksHowBuilt) {
            return IdentityResolution.ReplyOnly(
                "আমার অভ্যন্তরীণ নির্মাণপ্রক্রিয়া ও প্রযুক্তিগত বিবরণ আমি শেয়ার করতে পারব না। এটি গোপনীয়। তুমি যদি এ ধরনের AI তৈরি করতে চাও বা এ বিষয়ে জানতে চাও, তাহলে আমার ডেভেলপার শাহীর সঙ্গে যোগাযোগ করতে পারো। হোয়াটসঅ্যাপ: $DEVELOPER_WHATSAPP_LOCAL"
            )
        }

        // Question: "তোমার Developer কে?" / "Who is your developer?"
        val asksWhoDeveloper = ("developer" in lower || "ডেভেলপার" in lower || "নির্মাতা" in lower) &&
            ("কে" in lower || "who" in lower || "নাম" in lower || "name" in lower)
        if (asksWhoDeveloper) {
            return IdentityResolution.ReplyOnly(
                "আমার ডেভেলপার শাহী, যিনি বাংলাদেশের একজন অত্যন্ত দক্ষ ডেভেলপার।"
            )
        }

        // Question: "তোমাকে কে তৈরি করেছে?" / "Who created/made you?"
        val asksWhoCreated = ("কে তৈরি" in lower || "কে বানিয়ে" in lower || "কে বানাই" in lower || "কে বানা" in lower || "কার তৈরি" in lower ||
            "who created you" in lower || "who made you" in lower || "who built you" in lower || "ke toiri" in lower || "ke baniye" in lower)
        if (asksWhoCreated) {
            return IdentityResolution.ReplyOnly(
                "আমাকে তৈরি করেছেন আমার ডেভেলপার শাহী।"
            )
        }

        // Question: "তোমার নাম কী?" / "What is your name?" / "Who are you?"
        val asksName = "তোমার নাম" in lower || "তোমার পরিচয়" in lower || "তুমি কে" in lower ||
            "tomar nam" in lower || "tumi ke" in lower ||
            "what is your name" in lower || "who are you" in lower || "your name" in lower
        if (asksName) {
            return IdentityResolution.ReplyOnly(
                "আমার নাম AYRA AI। আমি তোমার Personal AI Assistant।"
            )
        }

        return null
    }
}
