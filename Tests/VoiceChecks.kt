package tests

import Legado.*
import System.Net.Http.HttpClient

internal suspend fun voices() {
    val wire = Server(true)
    val client = HttpClient(wire)
    val key = WebLibrary(endpoint, "lgd_test", client)
    val url = "https://files.invalid/note?part=42&lang=zh"
    wire.reply = """{"counts":{"4":1},"keys":{"4":"q & z"}}"""
    val data = key.Summary(3, 2, ct).Key(4)
    check(wire.paths.last() == endpoint + "books/3/review/2/summary")
    val query = ReviewQuery(3, 2, 4, data, 1, "", "")
    wire.reply = """{"items":[{"id":"r","audioUrl":"$url","replies":[{"id":"1","audioUrl":"$url"}]}],"hasMore":false}"""
    val voice = key.Comments(query, ct).Items.single()
    check(wire.paths.last() == endpoint + "books/3/review/2/detail?para=4&page=1&paraData=q%20%26%20z")
    check(voice.AudioUrl == url)
    check(voice.Replies?.single()?.AudioUrl == url)
    wire.reply = """{"items":[{"id":"2","audioUrl":"$url","content":"附言"}],"hasMore":false}"""
    val reply = key.Comments(query.copy(ReviewId = "r"), ct).Items.single()
    check(wire.paths.last() == endpoint + "books/3/review/2/replies?para=4&page=1&paraData=q%20%26%20z&reviewId=r")
    check(reply.Content == "附言" && reply.AudioUrl == url)
    client.Dispose()
}
