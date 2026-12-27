package Legado

import System.Action

// One foreground login. Never retain the password after the HTTP request.
class SignIn(address: String, private val dispatch: (Action) -> Unit) {
    private val web = AccountLibrary(address)
    private val request = RequestSlot(dispatch)
    private var challenge: Challenge? = null
    private var submitted = false
    private var disposed = false
    val Account get() = web.Account

    fun Check(done: (Challenge) -> Unit, failed: (String) -> Unit) {
        request.run({ web.Configuration(it) }, { challenge = it; done(it) }, failed)
    }

    fun Submit(username: String, password: String, proof: String, success: (Session, String) -> Unit, failed: (String) -> Unit) {
        if (disposed || submitted) return
        if (challenge == null || challenge?.Required == true && proof.isBlank()) {
            failed("请先完成人机验证。")
            return
        }
        submitted = true
        request.run({ web.Login(username, password, proof, it); web.Ticket },
            { success(Session(web, web.Label, dispatch), it) }, failed)
    }

    fun Restore(saved: String, success: (Session, String) -> Unit, failed: (String) -> Unit) {
        request.run({ web.Resume(saved, it); web.Ticket }, { success(Session(web, web.Label, dispatch), it) }, failed)
    }

    fun Dispose() {
        disposed = true
        request.close()
    }
}
