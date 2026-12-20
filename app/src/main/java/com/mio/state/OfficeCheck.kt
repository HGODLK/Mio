package com.mio.state

import android.content.Context
import java.io.File

internal object OfficeCheck {
    fun fonts(context: Context, root: File) {
        com.mio.ui.office.prepareOfficeFonts(context)
        val dir = File(root, "usr/local/share/fonts/mio")
        dir.mkdirs()
        for (weight in listOf("Regular", "Bold")) {
            val src = File(context.dataDir, "user/fonts/SarasaUiSC-$weight.ttf")
            if (src.isFile) src.copyTo(File(dir, src.name), overwrite = true)
        }
    }

    // 仅管理独立虚拟环境，保留系统已安装的公共依赖与用户自己的浏览器。
    val install = """
        set -eu
        export DEBIAN_FRONTEND=noninteractive
        apt-get update -qq
        apt-get install -y --no-install-recommends libicu-dev fontconfig python3-venv ca-certificates
        fc-cache -f /usr/local/share/fonts/mio
        if [ -e /opt/mio-office ] && [ ! -f /opt/mio-office/.mio-managed ]; then exit 1; fi
        mkdir -p /opt/mio-office
        touch /opt/mio-office/.mio-managed
        python3 -m venv /opt/mio-office
        cd /opt/mio-office
        bin/pip install --disable-pip-version-check "playwright>=1.52,<2"
        export PLAYWRIGHT_BROWSERS_PATH=/opt/mio-office/browsers
        bin/playwright install --with-deps --only-shell chromium
        exe=$(find /opt/mio-office/browsers -type f \( -name headless_shell -o -name chrome-headless-shell \) | head -1)
        test -x "${'$'}exe"
        "${'$'}exe" --version
        ln -sf "${'$'}exe" bin/chromium
        if ! command -v chromium >/dev/null; then ln -s /opt/mio-office/bin/chromium /usr/local/bin/chromium; fi
    """.trimIndent()

    val remove = """
        if [ "$(readlink /usr/local/bin/chromium)" = /opt/mio-office/bin/chromium ]; then unlink /usr/local/bin/chromium; fi
        if [ -f /opt/mio-office/.mio-managed ]; then rm -rf /opt/mio-office; fi
        rm -f /usr/local/share/fonts/mio/SarasaUiSC-Regular.ttf /usr/local/share/fonts/mio/SarasaUiSC-Bold.ttf
    """.trimIndent()
}
