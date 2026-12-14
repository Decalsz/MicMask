package com.taocrypt.micmask

import org.junit.Test

class SizeFmtTest {
    @Test fun formats() {
        check(SizeFmt.of(0) == "0 KB")
        check(SizeFmt.of(100) == "1 KB")
        check(SizeFmt.of(3000) == "3 KB") { SizeFmt.of(3000) }
        check(SizeFmt.of(1048575) == "1024 KB")
        check(SizeFmt.of(1048576) == "1.0 MB")
        check(SizeFmt.of(55L * 1048576 + 300000) == "55.3 MB") { SizeFmt.of(55L * 1048576 + 300000) }
    }
}
