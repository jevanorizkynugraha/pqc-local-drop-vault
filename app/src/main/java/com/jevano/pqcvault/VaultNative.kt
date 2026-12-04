package com.jevano.pqcvault

object VaultNative {
    init {
        System.loadLibrary("pqc_vault")
    }

    external fun generateKeypair(): String
    external fun extractPublicKey(keyContent: String): String
    external fun encryptFd(inFd: Int, outFd: Int, pubKey: String): String
    external fun decryptFd(inFd: Int, outFd: Int, keyContent: String): String
}
