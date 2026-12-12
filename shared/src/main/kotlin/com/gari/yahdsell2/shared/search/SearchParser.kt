package com.gari.yahdsell2.shared.search

import com.gari.yahdsell2.shared.model.Catalog
import com.gari.yahdsell2.shared.model.SearchCriteria

/**
 * Turns everyday search text into filters, without any paid AI service.
 *
 * "used samsung phone under $200"  -> query "samsung phone", category Phones & Tablets,
 *                                     condition Used - Good, max price 20000 cents
 * "sofa between 50 and 150"        -> query "sofa", category Furniture, 5000..15000 cents
 */
object SearchParser {

    /** Keyword -> category. Checked in order, so more specific words come first. */
    private val categoryKeywords: List<Pair<String, List<String>>> = listOf(
        "Phones & Tablets" to listOf("phone", "phones", "iphone", "samsung galaxy", "smartphone", "tablet", "ipad", "tecno", "itel", "infinix", "huawei", "nokia", "pixel"),
        "Computers" to listOf("laptop", "laptops", "computer", "desktop", "macbook", "pc", "monitor", "printer", "keyboard", "mouse", "router", "chromebook"),
        "Appliances" to listOf("fridge", "refrigerator", "freezer", "stove", "oven", "microwave", "washing machine", "washer", "dryer", "kettle", "blender", "geyser", "air conditioner", "aircon", "iron", "toaster"),
        "Electronics" to listOf("tv", "television", "speaker", "speakers", "headphones", "earphones", "camera", "playstation", "ps4", "ps5", "xbox", "console", "radio", "solar panel", "inverter", "battery", "generator", "drone", "electronics"),
        "Vehicles" to listOf("car", "cars", "truck", "bakkie", "motorbike", "motorcycle", "bike", "bicycle", "toyota", "honda", "nissan", "mazda", "vehicle", "tyre", "tyres", "tire", "tires", "scooter"),
        "Property" to listOf("house", "flat", "apartment", "room", "stand", "plot", "land", "cottage", "rent", "office space"),
        "Furniture" to listOf("sofa", "couch", "table", "chair", "chairs", "bed", "mattress", "wardrobe", "desk", "shelf", "cabinet", "dresser", "furniture", "dining set", "lounge suite"),
        "Clothing & Apparel" to listOf("shirt", "shirts", "dress", "dresses", "shoes", "sneakers", "trainers", "jacket", "jeans", "trousers", "skirt", "suit", "hat", "clothes", "clothing", "boots", "handbag", "bag", "watch"),
        "Home & Garden" to listOf("garden", "lawn mower", "mower", "plant", "plants", "curtains", "rug", "carpet", "lamp", "pots", "kitchenware", "cutlery", "decor", "hose"),
        "Books, Movies & Music" to listOf("book", "books", "novel", "textbook", "dvd", "movie", "vinyl", "guitar", "piano", "keyboard piano", "drum", "drums", "music"),
        "Collectibles & Art" to listOf("painting", "art", "sculpture", "antique", "collectible", "coin", "coins", "stamps", "carving"),
        "Sports & Outdoors" to listOf("gym", "dumbbell", "dumbbells", "treadmill", "football", "soccer ball", "tent", "camping", "fishing", "golf", "cricket", "rugby", "weights", "sports"),
        "Toys & Hobbies" to listOf("toy", "toys", "lego", "puzzle", "doll", "board game", "game", "games"),
        "Baby & Kids" to listOf("pram", "stroller", "cot", "crib", "baby", "nappies", "diapers", "car seat", "kids"),
        "Health & Beauty" to listOf("perfume", "makeup", "lotion", "hair", "wig", "weave", "skincare", "beauty", "cosmetics"),
        "Tools & Equipment" to listOf("drill", "grinder", "welder", "welding", "toolbox", "tools", "spanner", "ladder", "compressor", "saw", "hammer", "equipment"),
        "Services" to listOf("repair", "repairs", "plumber", "plumbing", "electrician", "cleaning", "tutor", "tutoring", "transport", "delivery", "service", "services")
    )

    private val conditionKeywords: List<Pair<String, List<String>>> = listOf(
        "Used - Like New" to listOf("like new", "as new", "barely used", "mint"),
        "New" to listOf("brand new", "new", "sealed", "unused"),
        "Used - Fair" to listOf("fair condition", "fair", "worn", "for parts", "spares"),
        "Used - Good" to listOf("good condition", "second hand", "second-hand", "secondhand", "pre-owned", "used")
    )

    private val stopWords = setOf(
        "a", "an", "the", "i", "im", "i'm", "am", "want", "wanna", "need", "looking", "look", "for", "to", "buy",
        "find", "me", "show", "any", "some", "please", "pls", "plz", "with", "in", "on", "of", "and", "or", "that",
        "is", "are", "cheap", "cheapest", "affordable", "good", "condition", "price", "priced", "usd", "dollars",
        "dollar", "bucks", "something", "anything", "items", "item", "sale", "selling", "sell", "get", "can", "you",
        "help", "where", "there", "have", "has", "do", "near", "around", "nearby", "my", "area", "hi", "hello", "hey"
    )

    private val number = """\$?\s*(\d+(?:[.,]\d+)?)\s*(k)?\s*(?:usd|dollars?|bucks|\$)?"""

    private val betweenRegex = Regex("""\b(?:between|from)\s+$number\s+(?:and|to|-)\s+$number""", RegexOption.IGNORE_CASE)
    private val rangeRegex = Regex("""$number\s*(?:-|to)\s*$number""", RegexOption.IGNORE_CASE)
    private val maxRegex = Regex("""\b(?:under|below|less than|max|maximum|up to|upto|cheaper than|no more than|<)\s*$number""", RegexOption.IGNORE_CASE)
    private val minRegex = Regex("""\b(?:over|above|more than|min|minimum|at least|from|>)\s*$number""", RegexOption.IGNORE_CASE)

    fun parse(text: String): SearchCriteria {
        var rest = " " + text.lowercase().replace(Regex("""[!?,;:()"]"""), " ") + " "
        var minCents: Long? = null
        var maxCents: Long? = null

        betweenRegex.find(rest)?.let { m ->
            val a = toCents(m.groupValues[1], m.groupValues[2])
            val b = toCents(m.groupValues[3], m.groupValues[4])
            minCents = minOf(a, b); maxCents = maxOf(a, b)
            rest = rest.replace(m.value, " ")
        }
        if (minCents == null && maxCents == null) {
            maxRegex.find(rest)?.let { m ->
                maxCents = toCents(m.groupValues[1], m.groupValues[2]); rest = rest.replace(m.value, " ")
            }
            minRegex.find(rest)?.let { m ->
                minCents = toCents(m.groupValues[1], m.groupValues[2]); rest = rest.replace(m.value, " ")
            }
        }
        if (minCents == null && maxCents == null) {
            rangeRegex.find(rest)?.let { m ->
                val a = toCents(m.groupValues[1], m.groupValues[2])
                val b = toCents(m.groupValues[3], m.groupValues[4])
                minCents = minOf(a, b); maxCents = maxOf(a, b)
                rest = rest.replace(m.value, " ")
            }
        }

        var condition: String? = null
        loop@ for ((name, words) in conditionKeywords) {
            for (w in words) {
                val r = Regex("""\b${Regex.escape(w)}\b""")
                if (r.containsMatchIn(rest)) {
                    condition = name
                    rest = r.replace(rest, " ")
                    break@loop
                }
            }
        }

        val category = suggestCategory(rest)

        val keywords = rest.split(Regex("""\s+"""))
            .map { it.trim('.', '-', '\'', '$') }
            .filter { it.isNotBlank() && it !in stopWords && it.any(Char::isLetterOrDigit) }
            .filterNot { it.all { c -> c.isDigit() || c == '.' } }
        val query = keywords.joinToString(" ").takeIf { it.isNotBlank() }

        return SearchCriteria(
            query = query,
            category = category,
            condition = condition,
            minPriceCents = minCents,
            maxPriceCents = maxCents
        )
    }

    /** Best category for a listing title or a search, or null when nothing matches. */
    fun suggestCategory(text: String): String? {
        val t = " " + text.lowercase() + " "
        for ((category, words) in categoryKeywords) {
            if (words.any { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(t) }) return category
        }
        return null
    }

    /** Category from on-device image labels (used by visual search). */
    fun categoryFromLabels(labels: List<String>): String? =
        labels.asSequence().mapNotNull { suggestCategory(it) }.firstOrNull()

    private fun toCents(amount: String, thousands: String): Long {
        val value = amount.replace(',', '.').toDoubleOrNull() ?: 0.0
        val scaled = if (thousands.equals("k", ignoreCase = true)) value * 1000 else value
        return Math.round(scaled * 100)
    }

    init {
        // Keep the keyword table in step with the category list.
        require(categoryKeywords.all { it.first in Catalog.categories })
        require(conditionKeywords.all { it.first in Catalog.conditions })
    }
}
