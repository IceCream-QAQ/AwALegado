// Synthetic book source for a throwaway legado-web instance. No network IO.
var config = { bookSourceUrl: "https://test.invalid", bookSourceName: "本机评论测试", bookSourceType: 0 };
var picture = "__IMAGE__";
var audio = "__VOICE__";
var emoji = '<img class="emoji" alt="书" src="' + picture + '">';
function search() { return [
    {name: "雾中邮路", author:"渡口", bookUrl:"https://test.invalid/book", coverUrl:audio+'/custom.png'},
    {name: "十二座桥", author:"渡口", bookUrl:"https://test.invalid/scroll", coverUrl:audio+'/broken.png'}
]; }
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
        // Provide enough reading distance before chapter 9 for even a tall
        // tablet to advance past the history limit before it preloads that chapter.
        var paragraphs = n === 9 ? 30 : n === 8 ? 18 : 4;
        for (var i = 0; i < paragraphs; i++) text += "\n水波向岸边荡去。";
        return text;
    }
    if (chapter.url.indexOf('two') >= 0) return '第二天风停了。';
    return '六点二十分，渡口刚刚亮灯。\n\n售票窗下的那只猫还在睡，尾巴卷成了一个问号。\n我从口袋里掏出一张旧票，背面是母亲画的地图。\n沿着虚线走到尽头，那里只有一座小小的邮亭。\n风把门上的铃铛吹得叮当响。';
}
function getAuthorSay() { return {name:'渡口', text:'这个故事写于一个初春的傍晚。'}; }
function getReviewSummary(chapter) {
    if (chapter.url.indexOf('two') >= 0 || chapter.url.indexOf('/flow/') >= 0) return [];
    return [{paraIndex:-1,count:3},{paraIndex:-2,count:32},{paraIndex:-3,count:1},
            {paraIndex:2,count:3,paraData:'段落 & +/?'},{paraIndex:4,count:1}];
}
function getReviewDetail(chapter,book,index,data,page) {
    if (Number(index) === 4) return {items:[
        {id:'v',name:'小满',avatar:audio+'/avatar.png',content:{audio:audio+'/comment.wav',replyCount:2},
         replies:[{id:'v1',name:'迟夏',avatar:picture,content:{text:'听到了。',audio:audio+'/preview.wav'}}]}
    ]};
    if (Number(index) === 2 && data !== '段落 & +/?') throw '段落数据未正确传递';
    if (Number(index) === -2) {
        var items = [{id:'0', name:'白露', avatar:audio+'/avatar.png', content:{img:picture}}];
        items.push({id:'long',name:'渡口',avatar:picture,content:{text:'有很多回复。'+emoji,replyCount:48}});
        for (var n = 2; n < 32; n++) items.push({
            id:String(n),name:'渡口',avatar:audio+'/avatar.png',
            content:{text:'第 ' + n + ' 条章末评论。' + (n%3===0 ? emoji : ''),likeCount:n,
                img:n===31 ? audio+'/reply.png' : null}
        });
        return {items:items};
    }
    if (Number(page) === 2) return {items:[{id:'3',name:'秋灯',content:{text:'第三条评论，来自第二页。',img:'data:image/png;base64,YWJj'}}]};
    var first = Number(index) === 2 ? '问号这个比喻很好，好像它也在等谁回来。' : '读到这里，突然很想回一趟家。';
    return {items:[
        {id:'r 1/&+',name:'小满',avatar:audio+'/avatar.png',content:{text:first, img:picture, time:'昨天',likeCount:12,replyCount:3,
            audio:Number(index) === -1 ? audio+'/chapter.wav' : null},
            replies:[{id:'a',name:'白露',avatar:picture,content:'我也注意到了。' + emoji}]},
        {id:'r2', name:'春山', avatar:audio+'/broken-avatar.png', content:{img:picture,replyCount:1}}
    ],nextPageUrl:'next'};
}
function getReviewReplies(chapter,book,index,data,id,page) {
    if (id === 'long') {
        var replies = [];
        for (var i = 0; i < 48; i++) replies.push({
            id:'long-'+i,name:'读者'+i,avatar:audio+'/avatar.png',
            content:{text:'第 '+i+' 条回复。' + (i%2===0 ? emoji : '这条回复会换行，测试不同高度的回复和滚动位置。'),
                audio:i%4===0 ? audio+'/comment.wav' : null}
        });
        return {items:replies};
    }
    if (id === 'v') return {items:[{id:'v2',name:'秋灯',avatar:audio+'/reply.png',content:{audio:audio+'/reply.wav',replyToName:'小满'}}]};
    if (id === 'r2' && Number(index) === -1) throw '此条评论的回复暂不可用';
    if (id === 'r2') return {items:[{id:'a',name:'桥头',content:'第二组的独立回复。'}]};
    if (id !== 'r 1/&+') throw '评论 ID 传递错误';
    if (Number(page) === 2) return {items:[{id:'c',name:'秋灯',content:'来自第二页回复。'}]};
    return {items:Number(page) === 1 ? [
        {id:'a',name:'白露',avatar:picture,content:'我也注意到了。'},
        {id:'b',name:'山岚',avatar:audio+'/reply.png',content:{text:'猫也在等那艘船吧。<img src="' + picture + '">',replyToName:'小满'}}
    ] : []};
}
