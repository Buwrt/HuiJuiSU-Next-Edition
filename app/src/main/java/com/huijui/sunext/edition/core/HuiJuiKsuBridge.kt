package com.huijui.sunext.edition.core

object HuiJuiKsuBridge {
    init {
        System.loadLibrary("huijui")
    }

    external fun checkKsuAlive(): Boolean
    external fun escalateRoot(): Boolean
}
