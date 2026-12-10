package com.kabir.core

enum class Connection(val title: String, val help: String) {
    NOT_CONFIGURED("Backend not configured", "Open Settings and enter your server address and app token."),
    CONNECTING("Connecting", "Checking the server."),
    ONLINE("AI Online", "The AI answered a live check."),
    NO_INTERNET("Internet unavailable", "Turn on Wi-Fi or mobile data, then retry."),
    UNREACHABLE("Server unreachable", "Check that the server is running and the address is right, then retry."),
    AUTH_ERROR("Authentication error", "The app token must exactly match APP_TOKEN on the server."),
    AI_UNAVAILABLE("AI provider unavailable", "The server is up but the AI call failed. Check the API key and model."),
}

object ConnectionRules {
    /** httpStatus is null when nothing answered. Only a verified AI reply counts as online. */
    fun classify(configured: Boolean, internet: Boolean, httpStatus: Int?, aiOk: Boolean?): Connection = when {
        !configured -> Connection.NOT_CONFIGURED
        !internet -> Connection.NO_INTERNET
        httpStatus == 401 || httpStatus == 403 -> Connection.AUTH_ERROR
        httpStatus == null || httpStatus !in 200..299 -> Connection.UNREACHABLE
        aiOk == true -> Connection.ONLINE
        else -> Connection.AI_UNAVAILABLE
    }
}
