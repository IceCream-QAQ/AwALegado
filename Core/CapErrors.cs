namespace Legado;

// No endpoint, response body, proof, exception text or arbitrary script output
// is ever echoed to the user or written to the diagnostic stream.
public static class CapErrors
{
    public static string Explain(string incoming, bool scriptPolicyNotice)
    {
        var (code, message) = incoming switch
        {
            "instr_timeout" => (incoming, "Cap 浏览器检查超时，尚未提交登录。"),
            "instr_csp_blocked" => (incoming, "网页安全策略阻止了 Cap 检查。"),
            "instr_blocked" or "instr_env_failed" or "instr_script_failed" or "instr_natives_tampered" =>
                (incoming, "Cap 未能完成浏览器检查。"),
            "network_error" => (incoming, "未能获取验证请求，可能是网络、跨域限制或服务拒绝。"),
            "challenge_parse_error" or "challenge_unsupported" or "missing_endpoint" =>
                (incoming, "验证服务返回的内容与内置组件不兼容。"),
            "worker_spawn_failed" or "wasm_load_failed" or "unsupported" =>
                (incoming, "当前 WebView 无法启动验证组件。"),
            "redeem_failed" or "invalid_solution" or "invalid_expires" or "solve_failed" =>
                (incoming, "Cap 没有签发有效票据。"),
            "timeout" => (incoming, "等待验证结果超时。"),
            _ => ("unknown", "Cap 验证未完成。")
        };
        Console.Error.WriteLine($"[Cap] {code} scriptPolicyNotice={scriptPolicyNotice}");
        return $"{message}（{code}）请改用原站网页登录。";
    }
}
