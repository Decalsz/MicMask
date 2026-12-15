package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDirDiagTest {
    @Test fun actions() {
        assertEquals(ModelDirDiag.Action.OK, ModelDirDiag.action(ModelDirDiag.Kind.DIR, true))
        assertEquals(ModelDirDiag.Action.FAIL, ModelDirDiag.action(ModelDirDiag.Kind.DIR, false))
        assertEquals(ModelDirDiag.Action.MKDIR, ModelDirDiag.action(ModelDirDiag.Kind.MISSING, false))
        assertEquals(ModelDirDiag.Action.REMOVE_AND_MKDIR, ModelDirDiag.action(ModelDirDiag.Kind.LINK_DANGLING, false))
        assertEquals(ModelDirDiag.Action.REMOVE_AND_MKDIR, ModelDirDiag.action(ModelDirDiag.Kind.FILE, true))
        assertEquals(ModelDirDiag.Action.OK, ModelDirDiag.action(ModelDirDiag.Kind.LINK_OK, true))
        assertEquals(ModelDirDiag.Action.FAIL, ModelDirDiag.action(ModelDirDiag.Kind.UNKNOWN, true))
    }

    @Test fun recognizeErrors() {
        // 旧注入端（2.1.3 实测原文）
        assertTrue(ModelDirDiag.isModelDirError("ERROR|ErrnoException: open failed: ENOENT (No such file or directory)"))
        assertTrue(ModelDirDiag.isModelDirError("ERROR|IOException: MODELDIR|/data/local/tmp/micmask-models：不存在；错误 EACCES"))
        assertFalse(ModelDirDiag.isModelDirError("传模型超时"))
        assertFalse(ModelDirDiag.isModelDirError(null))
        assertEquals("/data/local/tmp/micmask-models：不存在；错误 EACCES",
            ModelDirDiag.extract("ERROR|IOException: MODELDIR|/data/local/tmp/micmask-models：不存在；错误 EACCES"))
        assertEquals("ErrnoException: open failed: ENOENT", ModelDirDiag.extract("ERROR|ErrnoException: open failed: ENOENT"))
    }

    @Test fun detailLine() {
        val d = ModelDirDiag.detail("/data/local/tmp/micmask-models", ModelDirDiag.Kind.LINK_DANGLING, ModelDirDiag.Kind.DIR, "ENOENT", 2000, "/sdcard/x")
        assertTrue(d.contains("失效软链接")); assertTrue(d.contains("→ /sdcard/x")); assertTrue(d.contains("ENOENT")); assertTrue(d.contains("uid 2000"))
    }
}
