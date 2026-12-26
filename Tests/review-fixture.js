// Synthetic book source for a throwaway legado-web instance. No network IO.
var config = { bookSourceUrl: "https://test.invalid", bookSourceName: "本机评论测试", bookSourceType: 0 };
function search() { return [{name: "雾中邮路", author:"渡口", bookUrl:"https://test.invalid/book"}]; }
function getChapters(book) {
    if (book.bookUrl.indexOf("/scroll") >= 0) {
        var chapters = [];
        for (var i = 0; i < 12; i++) {
            chapters.push({ title:"水路 " + i, url:"https://test.invalid/flow/" + i, isVolume:i === 1 });
        }
        return chapters;
    }
    return [
        {title: '第一章　候船室', url: 'https://test.invalid/chapters/one'},
        {title: '第二章　风的方向', url: 'https://test.invalid/chapters/two'}
    ];
}
function getContent(chapter) {
    if (chapter.url.indexOf("/flow/") >= 0) {
        var n = Number(chapter.url.split("/").pop());
        if (n === 10) throw new Error("测试章节暂时不可用");
        var text = "小船经过第 " + n + " 座桥。";
        for (var i = 0; i < (n === 9 ? 30 : 4); i++) text += "\n水波向岸边荡去。";
        return text;
    }
    if (chapter.url.indexOf('two') >= 0) return '第二天风停了。';
    return '六点二十分，渡口刚刚亮灯。\n\n售票窗下的那只猫还在睡，尾巴卷成了一个问号。\n我从口袋里掏出一张旧票，背面是母亲画的地图。\n沿着虚线走到尽头，那里只有一座小小的邮亭。\n风把门上的铃铛吹得叮当响。';
}
function getAuthorSay() { return {name:'渡口', text:'这个故事写于一个初春的傍晚。'}; }
function getReviewSummary(chapter) {
    if (chapter.url.indexOf('two') >= 0 || chapter.url.indexOf('/flow/') >= 0) return [];
    return [{paraIndex:-1,count:3},{paraIndex:-2,count:1},{paraIndex:-3,count:1},
            {paraIndex:2,count:3,paraData:'段落 & +/?'},{paraIndex:4,count:1}];
}
function getReviewDetail(chapter,book,index,data,page) {
    if (Number(index) === 2 && data !== '段落 & +/?') throw '段落数据未正确传递';
    if (Number(page) === 2) return {items:[{id:'3',name:'秋灯',content:'第三条评论，来自第二页。'}]};
    var first = Number(index) === 2 ? '问号这个比喻很好，好像它也在等谁回来。' : '读到这里，突然很想回一趟家。';
    return {items:[
        {id:'r 1/&+',name:'小满',content:{text:first, time:'昨天',likeCount:12,replyCount:2},
            replies:[{id:'a',name:'白露',content:'我也注意到了。'}]},
        {id:'r2', name:'春山', content:'渡口的灯光很有画面感。'}
    ],nextPageUrl:'next'};
}
function getReviewReplies(chapter,book,index,data,id,page) {
    if (id !== 'r 1/&+') throw '评论 ID 传递错误';
    return {items:Number(page) === 1 ? [
        {id:'a',name:'白露',content:'我也注意到了。'},
        {id:'b',name:'山岚',content:{text:'猫也在等那艘船吧。',replyToName:'小满'}}
    ] : []};
}
