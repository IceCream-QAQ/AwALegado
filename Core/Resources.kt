package Legado

import System.IO.MemoryStream

object Resources {
    fun Read(name: String): UByteArray {
        val stream = Wire.OpenResource(name)
        try {
            val buffer = MemoryStream()
            try {
                stream.CopyTo(buffer)
                return buffer.ToArray()
            } finally { buffer.Dispose() }
        } finally { stream.Dispose() }
    }
}
