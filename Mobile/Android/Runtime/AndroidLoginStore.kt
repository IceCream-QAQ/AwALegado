package awalegado.mobile

import Android.Content.Context
import Android.Security.Keystore.KeyGenParameterSpec
import Android.Security.Keystore.KeyStorePurpose
import Java.Security.IKey
import Java.Security.KeyStore
import Javax.Crypto.Cipher
import Javax.Crypto.CipherMode
import Javax.Crypto.KeyGenerator
import Javax.Crypto.Spec.GCMParameterSpec
import Legado.LoginStore
import System.IDisposable
import System.IO.*
import System.Text.Encoding

private const val provider = "AndroidKeyStore"
private const val algorithm = "AES/GCM/NoPadding"
private const val nonceLength = 12
private const val tagBits = 128

private inline fun <T : IDisposable, R> T.scoped(block: (T) -> R): R {
    try { return block(this) } finally { Dispose() }
}

// Keep the installed app's key and envelope format. The key never leaves Keystore.
internal class AndroidLoginStore(private val context: Context) : LoginStore() {
    private val alias = Slot + ".aes"
    private val purpose = Encoding.UTF8.GetBytes(Slot)
    private val path get() = Path.Combine(context.NoBackupFilesDir?.AbsolutePath ?: throw IOException(), "login.v1")

    private fun openStore(): KeyStore {
        val store = checkNotNull(KeyStore.GetInstance(provider))
        store.Load(null)
        return store
    }

    private fun generateKey(): IKey =
        KeyGenParameterSpec.Builder(alias, KeyStorePurpose.Encrypt or KeyStorePurpose.Decrypt).scoped { builder ->
            builder.SetKeySize(256)
            builder.SetBlockModes("GCM")
            builder.SetEncryptionPaddings("NoPadding")
            checkNotNull(builder.Build()).scoped { spec ->
                checkNotNull(KeyGenerator.GetInstance("AES", provider)).scoped { generator ->
                    generator.Init(spec)
                    checkNotNull(generator.GenerateKey())
                }
            }
        }

    override fun Read(): String? {
        val envelope = try { File.ReadAllBytes(path) } catch (_: FileNotFoundException) { return null }
        if (envelope.size <= nonceLength + tagBits / 8) throw InvalidDataException()
        return openStore().scoped { store ->
            (store.GetKey(alias, null) ?: throw InvalidDataException()).scoped { key ->
                GCMParameterSpec(tagBits, envelope, 0, nonceLength).scoped { params ->
                    checkNotNull(Cipher.GetInstance(algorithm)).scoped { cipher ->
                        cipher.Init(CipherMode.DecryptMode, key, params)
                        cipher.UpdateAAD(purpose)
                        val clear = cipher.DoFinal(envelope, nonceLength, envelope.size - nonceLength)
                            ?: throw InvalidDataException()
                        try { Encoding.UTF8.GetString(clear) } finally { System.Array.Clear(clear) }
                    }
                }
            }
        }
    }

    override fun Write(data: String) {
        openStore().scoped { store ->
            (store.GetKey(alias, null) ?: generateKey()).scoped { key ->
                checkNotNull(Cipher.GetInstance(algorithm)).scoped { cipher ->
                    cipher.Init(CipherMode.EncryptMode, key)
                    cipher.UpdateAAD(purpose)
                    val iv = cipher.GetIV() ?: throw InvalidDataException()
                    if (iv.size != nonceLength) throw InvalidDataException()
                    val target = path
                    val temp = "$target.tmp"
                    val clear = Encoding.UTF8.GetBytes(data)
                    try {
                        val encrypted = checkNotNull(cipher.DoFinal(clear))
                        FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None).scoped { file ->
                            file.Write(iv, 0, iv.size)
                            file.Write(encrypted, 0, encrypted.size)
                            file.Flush(true)
                        }
                        File.Move(temp, target, true)
                    } finally {
                        System.Array.Clear(clear)
                        File.Delete(temp)
                    }
                }
            }
        }
    }

    override fun Delete() {
        File.Delete(path)
        File.Delete(path + ".tmp")
        openStore().scoped { if (it.ContainsAlias(alias)) it.DeleteEntry(alias) }
    }
}
