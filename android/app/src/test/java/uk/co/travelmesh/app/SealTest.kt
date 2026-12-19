package uk.co.travelmesh.app

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SealTest {
    @Test fun sealForWeb() {
        val key = "Zm9vYmFyYmF6cXV4MTIzNDU2Nzg5MGFiY2RlZmdoaWo" // 32 bytes, base64url
        println("SEALED " + ShareService.seal(key, "{\"la\":51.31882,\"lo\":-0.5578,\"acc\":12,\"t\":1,\"n\":\"Ray\",\"exp\":0}"))
    }
}
