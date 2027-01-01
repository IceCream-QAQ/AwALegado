package awalegado

import AwAUI.UI.Button
import AwAUI.UI.Node
import AwAUI.UI.Role
import AwAUI.Svg.SvgDocument
import System.Globalization.CultureInfo
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

private const val chineseName = "云图"
private const val englishName = "Yuntu"
fun appDisplayName() = if (CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "zh") chineseName else englishName

private val brandMark = SvgDocument.Parse("""<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32" viewBox="0 0 32 32">
<path fill="currentColor" d="M3 7.5Q9 7.5 15 12V26Q10 22 3 22Z M29 7.5Q23 7.5 17 12V26Q22 22 29 22Z"/>
<path fill="currentColor" opacity=".62" d="M6 3Q12 3 16 7Q20 3 26 3V6Q20 6 16 10Q12 6 6 6Z"/>
</svg>""")

internal fun UiScope.brand() {
    HStack(9) {
        VStack { Icon(brandMark).size(22) }.classes("mark").size(30)
        HStack(6) {
            Text(chineseName).fontSize(17).bold()
            Text(englishName).fontSize(14).classes("secondary").css("font-weight:500;letter-spacing:-0.2px")
        }.id("brand-name")
    }.fixed()
}

internal fun <N : Node> N.fixed() = css("flex-shrink:0")
internal fun <N : Node> N.single() = css("white-space:nowrap;overflow:hidden;text-overflow:ellipsis;min-width:0")
internal fun <N : Node> N.pressed(value: Boolean) = configureElement {
    it.Attributes["aria-pressed"] = if (value) "true" else "false"
}
internal fun Button.segment(on: Boolean) = classes(if (on) "segment selected" else "segment").pressed(on)
internal fun <N : Node> N.toolbar(label: String) = classes("toolbar").accessibilityLabel(label).configureElement { it.Role = Role.Toolbar }
internal fun UiScope.divider() { VStack {}.width(1).height(16).classes("rule").fixed() }
internal fun UiScope.symbol(icon: String, label: String, action: () -> Unit): Button =
    Button(action = action) { Icon(icon).classes("glyph") }
        .classes("quiet symbol").accessibilityLabel(label)
internal fun UiScope.command(icon: String, label: String, action: () -> Unit): Button =
    Button(action = action) { HStack(7) { Icon(icon).size(15); Text(label) } }
        .classes("quiet command").accessibilityLabel(label)

val styles = """
* { font-family:"SF Pro Text","PingFang SC","Hiragino Sans GB","Microsoft YaHei","Noto Sans CJK SC","DejaVu Sans",sans-serif; }
.base {
  --canvas:#ffffff; --surface:#ffffff; --sidebar:#fafafa; --foreground:#171717;
  --secondary:#525252; --muted:#686868; --line:#e5e5e5; --input:#d4d4d4;
  --soft:#f5f5f5; --hover:#f0f0f0; --selected:#e9e9e9; --plate:#ffffff;
  --primary:#171717; --inverse:#fafafa; --pressed:#383838; --ring:#737373;
  --reading:#242424; --illustration:#ededed; --message:#f5f5f5;
  background-color:var(--canvas); color:var(--foreground); font-size:13px;
  width:100%; height:100%; min-height:0; min-width:0;
}
.base.night {
  --canvas:#101010; --surface:#191919; --sidebar:#171717; --foreground:#fafafa;
  --secondary:#d4d4d4; --muted:#a3a3a3; --line:#303030; --input:#454545;
  --soft:#252525; --hover:#2c2c2c; --selected:#343434; --plate:#434343;
  --primary:#f5f5f5; --inverse:#141414; --pressed:#dedede; --ring:#bdbdbd;
  --reading:#dfdfdf; --illustration:#222222; --message:#242424;
}
${readingPapers.joinToString("\n") { it.style }}
.base.contrast { --foreground:#000000; --secondary:#171717; --muted:#404040; --input:#525252; --line:#909090; --ring:#000000; --selected:#d4d4d4; }
.base.night.contrast { --foreground:#ffffff; --secondary:#fafafa; --muted:#e5e5e5; --input:#bfbfbf; --line:#858585; --ring:#ffffff; --selected:#464646; }
button { display:flex; align-items:center; justify-content:center; flex-shrink:0; cursor:pointer;
  color:var(--foreground); border:none; background-color:transparent;
  border-radius:6px; padding:0; height:30px; font-size:13px; }
/* :where keeps the input mode from raising selector specificity. */
:where([data-hover]) button:hover { background-color:var(--hover); }
button:active { background-color:var(--selected); }
button:focus-visible { outline:2px solid var(--ring); outline-offset:2px; }
button:disabled { opacity:0.38; cursor:default; }
.mark { align-items:center; justify-content:center; border-radius:8px; color:var(--inverse); background-color:var(--primary); }
.rule { background-color:var(--line); }
.secondary { color:var(--secondary); }
.muted { color:var(--muted); }
.label { color:var(--foreground); font-size:13px; font-weight:600; }
.note { color:var(--muted); font-size:13px; line-height:20px; }
.hint { color:var(--muted); font-size:12px; line-height:18px; }
.releaseBody { color:var(--secondary); font-size:14px; line-height:22px; white-space:pre-wrap; overflow-wrap:anywhere; }
.h1 { color:var(--foreground); font-size:23px; font-weight:700; letter-spacing:-0.4px; }
.heading { font-size:16px; font-weight:600; }
.serif { font-family:"Songti SC","STSong","Noto Serif CJK SC","PingFang SC",serif; }
.quiet { color:var(--secondary); }
.symbol { width:30px; }
.glyph { font-size:16px; }
:where([data-hover]) .quiet:hover, .quiet:active { color:var(--foreground); }
.command { padding:0 9px; }
.link { font-size:12px; color:var(--secondary); height:28px; }
:where([data-hover]) .link:hover, .link:active { color:var(--foreground); background-color:transparent; }
.primary, .outline { border-radius:7px; font-weight:500; height:36px; font-size:13px; padding:0 14px; }
.primary { color:var(--inverse); background-color:var(--primary); }
:where([data-hover]) .primary:hover, .primary:active { background-color:var(--pressed); }
.outline { border:1px solid var(--input); background-color:var(--surface); box-shadow:0 1px 2px #0000000a; }
:where([data-hover]) .outline:hover, .outline:active { background-color:var(--soft); }
.segments { padding:3px; border-radius:8px; background-color:var(--soft); flex-shrink:0; }
.segment { height:28px; width:31px; border-radius:5px; color:var(--muted); }
:where([data-hover]) .segment:hover, .segment:active { color:var(--foreground); background-color:var(--hover); }
.segment.selected { color:var(--foreground); background-color:var(--plate); box-shadow:0 1px 3px #00000021; }
.segment:focus-visible { outline-offset:0; }
.field { border:1px solid var(--input); border-radius:7px; height:37px; padding:0 10px; flex-shrink:0;
  background-color:var(--surface); color:var(--muted); box-shadow:0 1px 2px #00000008; }
.field input { color:var(--foreground); min-width:0; padding:0; height:100%; border:none;
  background-color:transparent; outline:none; font-size:13px; }
.field.search { height:32px; padding:0 8px; }
.field:focus-within { outline:2px solid var(--ring); outline-offset:-2px; border-color:transparent; }
.field button:focus-visible { outline:none; background-color:var(--selected); color:var(--foreground); }
.check { border-radius:4px; width:15px; height:15px; border:1px solid #a3a3a3; align-items:center; justify-content:center; }
.check.checked { border-color:var(--primary); background-color:var(--primary); color:var(--inverse); }
.notice { background-color:var(--message); color:var(--foreground); font-size:13px; line-height:19px; }
.syncNotice { position:absolute; top:8px; z-index:2; align-items:center; justify-content:center;
  padding:0 6px 0 12px; border:1px solid var(--line); border-radius:12px;
  background-color:var(--surface); color:var(--foreground); font-size:13px;
  box-shadow:0 3px 12px #0000001f; }
.compact .syncNotice .command { height:44px; min-width:44px; padding:0 6px; font-size:14px; }
.compact .syncNotice .symbol { width:44px; height:44px; }
.toolbar { height:54px; flex-shrink:0; padding:0 21px; border-bottom:1px solid var(--line); }
.sidebar { background-color:var(--sidebar); border-right:1px solid var(--line); flex-shrink:0; height:100%; }
.sidebarLabel { color:var(--muted); font-size:12px; font-weight:500; padding:0 9px; }
.nav { width:100%; height:34px; padding:0 10px; text-align:left; color:var(--secondary); }
.libraryOption { height:66px; text-align:left; border-radius:9px; padding:0 7px; }
.compact .libraryOption { height:70px; }
.libraryOption .plate { justify-content:center; align-items:center; }
.markEntry { text-align:left; height:auto; padding:15px 12px; border-radius:9px; }
.emptyTitle { font-size:24px; font-weight:650; letter-spacing:-0.5px; }
.compact .emptyTitle { font-size:22px; }
.emptyAction { height:40px; border-radius:9px; font-size:14px; }
.sidebarFooter { border-top:1px solid var(--line); padding:10px 0; }
.sidebar .nav.sideAction { justify-content:flex-start; padding:0 10px; }
.sourceBadge { font-size:11px; color:var(--muted); }
.compact .sourceBadge { font-size:12px; }
.compact .sidebar .symbol { width:44px; height:44px; }
.nav.current { background-color:var(--selected); color:var(--foreground); font-weight:600; }
.tile { min-width:0; padding:8px; height:233px; border-radius:9px; }
:where([data-hover]) .tile:hover { background-color:var(--soft); }
.row { height:56px; padding:0 10px; }
.nav:focus-visible, .tile:focus-visible, .row:focus-visible { background-color:var(--selected); outline:none; }
.nav.current:focus-visible { outline:2px solid var(--ring); outline-offset:-2px; }
.titlebar { font-size:15px; font-weight:600; }
.bottom { flex-shrink:0; height:48px; padding:0 20px; border-top:1px solid var(--line); }
.plate { background-color:var(--soft); border-radius:7px; }
.prose { color:var(--reading); }
.base.contrast .paperBody, .base.contrast .paperBody .prose, .base.contrast .paperBody .comment,
.base.contrast .paperBody .muted, .base.contrast .paperBody .note { color:var(--foreground); }
.discussion { width:322px; height:100%; flex-shrink:0; padding:0 17px;
  background-color:var(--sidebar); border-left:1px solid var(--line); }
button.reviewScrim { position:absolute; z-index:4;
  border-radius:0; background-color:#00000042; }
.discussion.reviewSheet { position:absolute; bottom:-100%; z-index:5; max-height:660px;
  border:1px solid var(--line); border-radius:20px; overflow:hidden; background-color:var(--canvas);
  box-shadow:0 8px 32px #00000024; }
.reviewGrip { background-color:var(--muted); opacity:0.48; }
.reviewSheet .symbol { width:44px; height:44px; }
.comment { padding:0 6px; height:28px; color:var(--secondary); border-radius:7px; }
:where([data-hover]) .comment:hover, .comment:active, .selectedComment { background-color:var(--selected); color:var(--foreground); }
.commentBody { font-size:14px; line-height:22px; overflow-wrap:anywhere; }
.reviewVoice { width:182px; max-width:100%; height:44px; border-radius:12px; padding:0 10px;
  align-self:flex-start; color:var(--foreground); background-color:var(--soft); font-size:13px; }
:where([data-hover]) .reviewVoice:hover { background-color:var(--selected); }
.voiceIcon { flex-shrink:0; border-radius:13px; background-color:var(--primary); color:var(--inverse);
  justify-content:center; align-items:center; }
.compact .reviewVoice { font-size:14px; }
.commentPicture { display:flex; max-width:100%; overflow:hidden; border-radius:8px; margin:5px 0; background-color:var(--soft); }
#picture-viewer { position:fixed; top:0; left:0; width:100%; height:100%; z-index:10; background-color:#101010f5; }
button.pictureBackdrop { background-color:transparent; border-radius:0; padding:12px; }
button.pictureClose { position:absolute; top:10px; right:10px; color:white; border-radius:22px; background-color:#242424c0; }
.avatar { align-items:center; justify-content:center; background-color:var(--selected); color:var(--secondary); }

.settingsPanel { position:relative; z-index:1; background-color:var(--canvas); border:1px solid var(--line); border-radius:16px;
  box-shadow:0 8px 32px #00000020; }
.markActions { padding:4px; align-items:center; }
.markActions .command { font-size:14px; padding:0 8px; }
.markRow { padding:12px 0 7px; border-bottom:1px solid var(--line); }
.excerpt { border-left:3px solid var(--input); padding:3px 10px; margin-top:6px;
  line-height:21px; color:var(--secondary); overflow-wrap:anywhere; }
.noteText { font-size:15px; line-height:23px; color:var(--foreground); overflow-wrap:anywhere; }
.noteEditor { height:130px; color:var(--foreground); font-size:16px; line-height:23px;
  padding:10px; background-color:var(--soft); border:1px solid var(--input); border-radius:10px; margin:14px 0; }
.noteEditor:focus { outline:none; border-color:var(--ring); }
.paperAuto { height:34px; color:var(--secondary); }
.paperChip { height:54px; border:1px solid #80808046; border-radius:10px; }
:where([data-hover]) .paperChip:hover, .paperChip:active { border-color:var(--secondary); }
.paperChip.chosen { border:2px solid var(--foreground); }
.compact .paperAuto { height:44px; }
.turnChoice { height:68px; color:var(--secondary); border:1px solid var(--line); border-radius:10px; }
.turnChoice.selected { color:var(--foreground); background-color:var(--soft); border:1.5px solid var(--foreground); }
.turnOption { height:auto; min-height:60px; padding:10px 0; text-align:left; }
.tightSwitches .turnOption { min-height:44px; padding:0; }
.switchTrack { height:24px; width:40px; padding:3px; border-radius:12px; background-color:#aaa; align-items:center; }
.switchTrack.checked { background-color:var(--primary); justify-content:flex-end; }
.switchKnob { background-color:#fff; box-shadow:0 1px 3px #00000030; }
.checked .switchKnob { background-color:var(--inverse); }
.base.compact { font-size:15px; }
.compact button { font-size:15px; }
.compact .glyph { font-size:20px; }
.compact .symbol { width:48px; height:48px; }
.compact .settingsPanel .symbol { width:44px; height:44px; }
.compact .link { height:44px; font-size:14px; }
.compact .command, .compact .primary, .compact .outline { height:48px; border-radius:10px; }
.compact .segments { border-radius:12px; }
.compact .segment { height:44px; width:44px; border-radius:9px; font-size:14px; }
.compact .field { height:50px; border-radius:10px; padding:0 13px; }
.compact .field.search { height:46px; }
.compact .field .symbol { width:44px; height:44px; }
.compact .field input { font-size:16px; }
.compact .label { font-size:14px; }
.compact .hint { font-size:13px; line-height:19px; }
.compact .note { font-size:14px; line-height:21px; overflow-wrap:anywhere; }
.compact .heading { font-size:18px; }
.compact .titlebar { font-size:17px; }
.compact .toolbar { height:56px; padding:0 8px; }
.compact .bottom { height:52px; padding:0 8px; }
.compact .nav { height:48px; border-radius:10px; }
.compact .tile { padding:0; }
.compact .row { padding:0; height:78px; }
.compact .panel { background-color:var(--canvas); border:none; }
.compact .comment { height:44px; min-width:44px; font-size:13px; padding:0 3px; }
/* Keep the 44px touch target while fitting the button into a normal line. */
.inlineReview .comment { display:inline-flex; vertical-align:middle; height:44px; min-width:44px;
  margin:-13px 0 -7px; padding:0 4px; line-height:16px; white-space:nowrap; user-select:none; }
.compact .commentBody { font-size:16px; line-height:25px; }
.panel { position:absolute; top:0; left:0; width:100%; height:100%; }
"""
