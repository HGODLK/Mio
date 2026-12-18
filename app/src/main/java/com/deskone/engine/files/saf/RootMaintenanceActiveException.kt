// Modified for DeskOne: 仅保留运行时状态读取所需的异常类型。

package com.deskone.engine.files.saf

class RootMaintenanceActiveException : IllegalStateException("root maintenance is active")
