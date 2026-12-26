# 原站登录与 Cap 验证

账号登录先请求 `/api/auth/config`。启用 Cap 时优先使用 SiteLoginView，在非持久化 WKWebView 中加载该服务的 `/login`。网页自行处理登录和验证，应用不注入表单脚本。只在用户点「连接书架」后接续当前应用窗口的同站会话，用相同服务器的 `/api/auth/me` 验证，再转到原生书架。验证前后都会检查主页面来源和路径。会话交接时发生导航，或者用户返回，都会丢弃过期结果。

「改用内置登录」保留了独立的 CapView 方案，密码由原生表单处理。内置验证绑定当前登录来源，不向网页传递账号、密码或登录会话。出错时只传递预定义的诊断类别，详细脚本错误和票据不写日志。

发布时直接嵌入 vendor 里的原始 npm 文件。更新时在本目录用下列命令从锁文件恢复依赖，核对许可证，并重新执行原生验证检查。

```sh
npm ci --ignore-scripts --no-audit --no-fund
cp node_modules/cap-widget/cap.min.js vendor/
cp node_modules/@cap.js/wasm/browser/cap_wasm_bg.wasm vendor/
cp node_modules/@cap.js/wasm/browser/hashwx.wasm vendor/
```

使用 [Cap 公开验证事件](https://capjs.js.org/guide/widget.html)，收到用户完成验证产生的结果后继续提交登录请求。组件不保存结果，服务端始终负责验票。未完成、已取消或已失效的请求不会重复提交。
