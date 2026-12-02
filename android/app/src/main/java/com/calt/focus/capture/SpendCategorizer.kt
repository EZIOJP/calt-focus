package com.calt.focus.capture

/**
 * Classifies a payment or order from merchant / title / body keywords.
 * Falls back to [fallback] when nothing specific matches.
 */
object SpendCategorizer {
    private val groceries = Regex(
        """(?i)\b(blinkit|zepto|instamart|bigbasket|bbnow|dunzo|dmart|d-mart|reliance fresh|reliance smart|more supermarket|spencer|milkbasket|licious|country delight|grofer|supermarket|kirana|fresh|veggie|dairy|milk)\b""",
    )
    private val food = Regex(
        """(?i)\b(swiggy|zomato|eatsure|dominos|domino's|pizza hut|mcdonald|kfc|burger king|subway|starbucks|cafe|coffee|chai|tea|bakery|biryani|restaurant|hotel|kitchen|bistro|mess|canteen|dhaba|barbeque|haldiram|behrouz|faasos|oven story|box8)\b""",
    )
    private val travel = Regex(
        """(?i)\b(irctc|ixigo|confirmtkt|redbus|abhibus|uber|ola|rapido|namma yatri|blusmart|metro|bmrc|dmrc|mmrc|fastag|toll|petrol|diesel|fuel|hpcl|bpcl|iocl|indian oil|bharat petroleum|indigo|air india|vistara|akasa|spicejet|makemytrip|goibibo|cleartrip|yatra|agoda|oyo|airbnb|train|flight|cab|auto|bus)\b""",
    )
    private val shopping = Regex(
        """(?i)\b(amazon|flipkart|myntra|ajio|nykaa|meesho|tatacliq|tata cliq|croma|reliance digital|vijay sales|decathlon|ikea|lenskart|mamaearth|boat|apple|samsung|nothing|uniqlo|zara|h&m|westside|max fashion|pantaloons|firstcry|pepperfry|urban ladder)\b""",
    )
    private val bills = Regex(
        """(?i)\b(airtel|jio|vi |vodafone|idea|bsnl|act fibernet|hathway|tata play|dish tv|bescom|msedcl|tata power|adani electricity|torrent power|indane|bharatgas|hp gas|piped gas|broadband|wifi|recharge|postpaid|prepaid|electricity|water bill|rent|nobroker|mygate|cred|insurance|lic|emi|loan|netflix|spotify|youtube premium|google one|icloud|prime video|hotstar|disney|chatgpt|openai|cursor|claude|github|vercel|aws|subscription)\b""",
    )
    private val health = Regex(
        """(?i)\b(apollo|1mg|tata 1mg|pharmeasy|netmeds|medplus|practo|cult\.?fit|cultfit|gym|fitness|hospital|clinic|doctor|diagnostic|thyrocare|lal path|pharmacy|medical|chemist|dental|optical|wellness)\b""",
    )
    private val entertainment = Regex(
        """(?i)\b(bookmyshow|pvr|inox|cinepolis|steam|playstation|xbox|epic games|riot|valorant|pubg|bgmi|bowling|gaming|arcade|concert|event|museum|park|club|pub|brewery|cinema|movie)\b""",
    )

    fun classify(text: String, fallback: EventCategory = EventCategory.PAYMENT): EventCategory {
        if (text.isBlank()) return fallback
        return when {
            groceries.containsMatchIn(text) -> EventCategory.GROCERIES
            food.containsMatchIn(text) -> EventCategory.FOOD_ORDER
            travel.containsMatchIn(text) -> EventCategory.TRAIN_JOURNEY
            health.containsMatchIn(text) -> EventCategory.HEALTH
            bills.containsMatchIn(text) -> EventCategory.BILLS
            entertainment.containsMatchIn(text) -> EventCategory.ENTERTAINMENT
            shopping.containsMatchIn(text) -> EventCategory.SHOPPING
            else -> fallback
        }
    }
}
