package Legado

object CapErrors {
    // Never log arbitrary input, endpoint, proof or script output.
    fun Explain(incoming: String, scriptPolicyNotice: Boolean): String {
        val message = when (incoming) {
            "instr_timeout" -> "Cap 浏览器检查超时，尚未提交登录。"
            "instr_csp_blocked" -> "网页安全策略阻止了 Cap 检查。"
            "instr_blocked", "instr_env_failed", "instr_script_failed", "instr_natives_tampered" -> "Cap 未能完成浏览器检查。"
            "network_error" -> "未能获取验证请求，可能是网络、跨域限制或服务拒绝。"
            "challenge_parse_error", "challenge_unsupported", "missing_endpoint" -> "验证服务返回的内容与内置组件不兼容。"
            "worker_spawn_failed", "wasm_load_failed", "unsupported" -> "当前 WebView 无法启动验证组件。"
            "redeem_failed", "invalid_solution", "invalid_expires", "solve_failed" -> "Cap 没有签发有效票据。"
            "timeout" -> "等待验证结果超时。"
            else -> null
        }
        val code = if (message == null) "unknown" else incoming
        System.Console.Error.WriteLine("[Cap] $code scriptPolicyNotice=$scriptPolicyNotice")
        return (message ?: "Cap 验证未完成。") + "（$code）请改用原站网页登录。"
    }
}
