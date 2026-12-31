package awalegado

import AwAUI.Svg.SvgDocument
import Legado.Book
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

// Stable local illustrations also serve as placeholders while loading.
private fun artwork(w: Int, h: Int, paths: String) = SvgDocument.Parse(
    """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $w $h" width="$w" height="$h">$paths</svg>""")

// The curves echo the paper edges in the welcome illustration.
private val hills = artwork(430, 166, """
    <circle cx="298" cy="64" r="40" fill="currentColor" opacity=".115"/>
    <path d="M180 47 Q188 46 193 52 Q198 44 208 43 M211 60 Q216 59 221 64 Q224 58 230 58 M223 34 Q231 32 235 38 Q242 31 248 32"
       stroke="currentColor" stroke-width="1.4" fill="none"/>
    <g stroke="currentColor" fill="none" stroke-width=".85">
""" + (0..33).joinToString("") { i ->
    val a = 158 - i * 2
    val b = 187 - i * 4
    """<path opacity=".38" d="M${15+i*3} 171 C155 ${a+10} 172 ${b-30} 258 ${a-2} S375 ${b-30} 451 ${b-56}"/>"""
} + "</g>")

internal fun UiScope.landscape(width: Int) {
    Icon(hills).width(width).height(width * 166 / 430).classes("secondary").css("align-self:end")
}

private val emptyBooks = artwork(256, 144, """
    <ellipse cx="128" cy="130" rx="107" ry="7" fill="currentColor" opacity=".065"/>
    <circle cx="128" cy="72" r="68" fill="currentColor" opacity=".04"/>
    <circle cx="154" cy="32" r="15" fill="currentColor" opacity=".09"/>
    <path d="M16 79L57 47L75 61L103 34L137 62L161 44L194 67L207 57L241 79Z" fill="currentColor" opacity=".09"/>
    <path d="M9 90L44 65L67 78L97 55L124 73L154 51L183 72L208 64L246 90Z" fill="currentColor" opacity=".13"/>
    <g fill="none" stroke="currentColor" stroke-linejoin="round" stroke-linecap="round">
        <path d="M75 28q5 0 8 4q3 -5 9 -6M102 17q4 0 6 3q2 -4 7 -5" stroke-width="1.7"/>
        <path d="M38 63L126 84L218 63V120Q160 115 128 132Q91 115 38 120Z" fill="currentColor" stroke-width="2.3"/>
        <path d="M45 61Q89 58 128 80Q167 58 211 61V114Q164 112 128 128Q92 112 45 114Z" fill="#fafafa" stroke="#585858" stroke-width="1"/>
        <path d="M52 54Q95 53 128 78Q161 53 204 54V109Q163 108 128 126Q93 108 52 109Z" fill="#fdfdfd" stroke="#555555" stroke-width="1.6"/>
        <path d="M128 78V125M65 68Q93 70 115 85M65 78Q93 80 115 94M65 88Q87 90 100 97M191 68Q163 70 141 85M191 78Q163 80 141 94M191 88Q170 90 151 101" stroke="#aaa" stroke-width="1.2"/>
    </g>
    <path d="M174 59L185 56V92L179 88L174 95Z" fill="#444"/>
""")

internal fun UiScope.emptyArtwork(width: Int) {
    Icon(emptyBooks).width(width).height(width * 9 / 16).classes("secondary")
}

private fun cover(body: String) = artwork(120, 170, body + """
    <path fill="#000000" opacity=".11" d="M0 0 H5 V170 H0Z"/>
    <path stroke="#ffffff" opacity=".35" d="M5 0 V170"/>
    <path stroke="#000000" opacity=".08" d="M7 0 V170"/>
    <rect x=".5" y=".5" width="119" height="169" fill="none" stroke="#000000" opacity=".09"/>
""")

private val jackets = listOf(
    cover("""<rect width="120" height="170" fill="#e5e5e5"/>
        <circle cx="80" cy="86" r="22" fill="#fcfcfc"/>
        <path fill="#b6b6b6" d="M0 89 L32 73 L66 98 L96 82 L127 110 V170 H0Z"/>
        <path fill="#6b6b6b" d="M0 94 L28 99 L50 115 L72 109 L120 98 V170 H0Z"/>
        <path fill="#cfcfcf" d="M0 119 H120 V170 H0Z"/>
        <path fill="#fefefe" d="M55 121 H108 L78 123 L91 125 L58 127 L76 124Z M85 137 L85 112 L73 137Z"/>
        <path fill="#2b2b2b" d="M0 105 Q28 107 44 132 L19 136 L54 139 L78 149 L90 155 H121 V170 H0Z M72 139 H94 L90 142 H77Z"/>"""),
    cover("""<rect width="120" height="170" fill="#292929"/>
        <circle cx="68" cy="111" r="31" fill="#8a8a8a"/>
        <g fill="none" stroke="#eeeeee" stroke-width=".9">""" +
        (0..19).joinToString("") { i ->
            """<path d="M-5 ${73+i*4} C40 ${144+i*3},75 ${40+i*4},125 ${83+i*4}"/>"""
        } + "</g>"),
    cover("""<rect width="120" height="170" fill="#b9b9b9"/>
        <circle cx="64" cy="101" r="34" fill="#dedede"/>
        <path fill="#f5f5f5" d="M0 133 L24 93 L43 108 L71 78 L124 135 V170 H0Z"/>
        <path fill="#8d8d8d" d="M47 133 L71 78 L82 89 L77 87 L91 108 L81 104 L98 127Z"/>
        <path fill="#454545" d="M0 106 L26 114 L54 135 L79 119 L124 107 V170 H0Z"/>
        <path fill="#e0e0e0" d="M88 121 Q29 146 82 146 Q131 149 59 170 H22 Q102 148 62 150 Q21 150 88 121"/>"""),
    cover("""<rect width="120" height="170" fill="#171717"/>
        <circle cx="84" cy="76" r="13" fill="#f0f0f0"/>
        <path fill="#414141" d="M0 85 Q30 113 126 106 V170 H0Z"/>
        <path fill="#656565" d="M0 132 Q81 118 126 96 V170 H0Z"/>
        <path fill="#0b0b0b" d="M0 129 Q50 107 126 145 V170 H0Z"/>
        <path fill="#adadad" d="M39 107 L45 104 L51 107 V113 H39Z M46 98 H43 V124 H46Z M48 103 L122 75 V94Z"/>
        <path fill="#f8f8f8" d="M38 113 H52 L57 149 H33Z M35 107 H54 L45 99Z"/>"""),
    cover("""<rect width="120" height="170" fill="#f3f3f3"/>
        <circle cx="41" cy="90" r="22" fill="#b1b1b1"/>
        <path fill="#cccccc" d="M0 112 L120 99 V170 H0Z"/>
        <path fill="#ededed" d="M0 119 L120 105 V114 L0 127Z"/>
        <path fill="#323232" d="M0 95 L85 78 L110 88 L107 90 L86 87 L20 101Z M81 84 H85 V130 H81Z M20 97 H25 V137 H20Z M0 144 L120 119 V127 L0 157Z M0 162 L120 133 V136 L0 168Z"/>"""),
    cover("""<rect width="120" height="170" fill="#565656"/>
        <path fill="none" stroke="#dddddd" stroke-width="2" d="M24 174 Q69 139 84 74 M41 158 L35 101 M54 142 L95 122"/>
        <path fill="#bcbcbc" d="M66 127 Q29 111 58 78 Q76 104 66 127 M75 103 Q79 80 107 83 Q103 102 75 103 M44 150 Q14 143 17 109 Q48 126 44 150 M58 140 Q87 111 111 126 Q89 151 58 140"/>
        <g fill="#eeeeee"><circle cx="78" cy="72" r="10"/><circle cx="92" cy="71" r="9"/><circle cx="84" cy="60" r="9"/></g><circle cx="84" cy="69" r="6" fill="#8f8f8f"/>""")
)

internal fun UiScope.jacket(book: Book, covers: ThumbnailList, w: Int, mini: Boolean = false, suffix: String = book.Id.toString()) {
    val position = covers.bind(book, book.Id, book.CustomCoverUrl, book.CoverUrl)
    val image = position?.image
    val name = book.Name
    val slot = ((book.Id - 1) % jackets.size).toInt()
    val h = (w * 17 + 6) / 12
    val frame = ZStack(Alignment.top) {
        if (image?.ready != true) Icon(jackets[slot]).width(w).height(h)
        if (!mini && image?.ready != true) {
            Text(if (name.length > 10) name.take(9) + "…" else name).classes("serif").bold()
                .fontSize(if (name.length > 5) (w / 8).coerceIn(12, 15) else (w / 7).coerceIn(13, 17)).width(w * 4 / 5)
                .css("text-align:center;margin-top:${w / 5}px;line-height:20px")
                .foregroundColor(Color(if (slot % 2 == 0) "#171717" else "#ffffff"))
        }
        if (image != null && !image.failed) Image(image).key("artwork").id("cover-$suffix")
            .width(w).height(h).css("object-fit:cover").accessibilityLabel("《$name》封面")
    }.width(w).height(h).fixed().css(if (mini) "border-radius:2px;overflow:hidden" else
        "border-radius:2px 5px 5px 2px;overflow:hidden;box-shadow:0 3px 6px #0000001a")
    if (position != null) frame.ref(position.bounds)
}
