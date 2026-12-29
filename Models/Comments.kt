package Legado

import System.Collections.Generic.Dictionary

class ReviewSummary(val Counts: Dictionary<Int, Int>, val Keys: Dictionary<Int, String>) {
    fun Count(para: Int) = if (Counts.ContainsKey(para)) Counts[para].coerceAtLeast(0) else 0
    fun Key(para: Int) = if (Keys.ContainsKey(para)) Keys[para].orEmpty() else ""
    fun Has(para: Int) = Count(para) > 0 || Keys.ContainsKey(para)
}

class ReviewItem {
    var Id: String? = null
    var Name: String? = null
    var Avatar: String? = null
    var ReplyToName: String? = null
    var Content: String? = null
    var Time: String? = null
    var ImageUrl: String? = null
    var AudioUrl: String? = null
    var ReplyCount: Int? = null
    var LikeCount: Int? = null
    var Replies: Array<ReviewItem>? = null

    val Likes get() = LikeCount ?: 0
    val TotalReplies get() = maxOf(ReplyCount ?: 0, (Replies?.size ?: 0))
    val Author get() = Name.orEmpty().ifBlank { "读者" }
}

class ReviewPage(val Items: Array<ReviewItem>, val NextCursor: String?, val HasMore: Boolean)
