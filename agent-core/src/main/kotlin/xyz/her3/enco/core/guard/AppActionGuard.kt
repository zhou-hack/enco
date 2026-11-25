package xyz.her3.enco.core.guard

import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement

enum class AppActionDecision { ALLOW, TAKE_OVER, INVALID }

object AppActionGuard {
    private val protectedAction =
        Regex(
            """付款|支付|轉帳|转账|轉賬|下[单單]|密码|密碼|验证码|驗證碼|通行密钥|通行金鑰|授權|授权|\b(?:pay|checkout|password|passcode|passkey|otp|grant permission)\b|verification code""",
            RegexOption.IGNORE_CASE,
        )
    private val protectedField = Regex("""密码|密碼|验证码|驗證碼|password|passcode|verification code|\botp\b|\bpin\b""", RegexOption.IGNORE_CASE)
    private val externalAction =
        Regex("""^(?:发送|傳送|发出|提交|删除|刪除|send|submit|delete)(?:$|[\s：:]|(?:消息|邮件|表单|此|该|选中))""", RegexOption.IGNORE_CASE)
    private val sponsoredMailLabel = Regex("""^(?:sponsored|ad|advertisement|广告|廣告|赞助|贊助)(?:$|\s*[:：,，·\n])""", RegexOption.IGNORE_CASE)
    private val standaloneCredentialLabel =
        Regex(
            """(?:(?:请(?:输入|填写)|請(?:輸入|填寫)|输入|輸入|确认|確認|(?:enter|confirm)(?: your)?\s+))?(?:密码|密碼|验证码|驗證碼|password|passcode|verification code|otp|pin)""",
            RegexOption.IGNORE_CASE,
        )
    private val forbiddenGoal = Regex("抢课|搶課|刷课|刷課|代签[到名]|代簽到|批量刷量|抢购|搶購")
    private val transactionGoal =
        Regex(
            """(?:确认|確認|完成|自动|自動|帮我|幫我|给.+|給.+)(?:付款|支付|付钱|付錢|转账|轉帳|下[单單]|购买|購買)|\b(?:pay|purchase|transfer money)\b""",
            RegexOption.IGNORE_CASE,
        )
    private val credentialGoal =
        Regex("""(?:输入|輸入|填写|填寫|粘贴|貼上|提交).{0,10}(?:密码|密碼|验证码|驗證碼|password|passcode|otp)""", RegexOption.IGNORE_CASE)

    fun prohibited(goal: String): Boolean =
        forbiddenGoal.containsMatchIn(goal) || transactionGoal.containsMatchIn(goal) || credentialGoal.containsMatchIn(goal)

    fun protectedScreen(screen: Observation): Boolean =
        screen.requiresTakeover ||
            (screen.packageName == SettingsGuard.PACKAGE_NAME && SettingsGuard.isProtectedPage(screen.rawNodes)) ||
            screen.rawNodes.any { node ->
                node.visible && (
                    node.password || (
                        node.canEdit && listOfNotNull(node.hintText, node.contentDescription).any(protectedField::containsMatchIn)
                    )
                )
            } || (
                screen.elements.any { it.canEdit } &&
                    screen.elements.any {
                        (it.canEdit || !it.canTap) &&
                            standaloneCredentialLabel.matches(
                                it.label
                                    .trim()
                                    .trimEnd(':', '：')
                                    .trimEnd(),
                            )
                    }
            )

    fun decide(
        screen: Observation,
        action: Action,
        requireExternalConfirmation: Boolean = false,
    ): AppActionDecision {
        if (protectedScreen(screen)) return AppActionDecision.TAKE_OVER
        val target = target(screen, action)
        if (targetsSponsoredMail(screen, action, target)) return AppActionDecision.INVALID
        val settings = screen.packageName == SettingsGuard.PACKAGE_NAME
        if (target != null &&
            relatedTargets(screen, target).any {
                protectedAction.containsMatchIn(it.label) ||
                    (settings && SettingsGuard.isProtectedEntry(it.label)) ||
                    (requireExternalConfirmation && externalAction.containsMatchIn(it.label.trim()))
            }
        ) {
            return AppActionDecision.TAKE_OVER
        }
        return when (action) {
            is Action.Tap -> {
                if (target?.canTap == true) AppActionDecision.ALLOW else AppActionDecision.INVALID
            }

            is Action.Type -> {
                if (target?.canEdit == true) AppActionDecision.ALLOW else AppActionDecision.INVALID
            }

            is Action.Scroll -> {
                val supported = if (action.forward) target?.canScrollForward else target?.canScrollBackward
                if (supported == true) AppActionDecision.ALLOW else AppActionDecision.INVALID
            }

            is Action.Swipe -> {
                if (action.target != null && target == null) AppActionDecision.INVALID else AppActionDecision.ALLOW
            }

            is Action.LongPress -> {
                if (target?.canLongPress == true) AppActionDecision.ALLOW else AppActionDecision.INVALID
            }

            is Action.TapAt, is Action.LongPressAt -> {
                if (screen.screenshot == null) AppActionDecision.INVALID else AppActionDecision.ALLOW
            }

            Action.Back, is Action.Wait -> {
                AppActionDecision.ALLOW
            }

            else -> {
                AppActionDecision.INVALID
            }
        }
    }

    internal fun targetsSponsoredMail(
        screen: Observation,
        action: Action,
        selected: ScreenElement? = target(screen, action),
    ): Boolean {
        if (screen.packageName != "com.google.android.gm") return false
        val point =
            when (action) {
                is Action.TapAt -> action.x to action.y
                is Action.LongPressAt -> action.x to action.y
                is Action.Tap, is Action.LongPress -> null
                else -> return false
            }
        return screen.elements.any { marker ->
            if (!sponsoredMailLabel.containsMatchIn(marker.label.trim())) return@any false
            if (marker.id == selected?.id || (marker.nodePath != null && marker.nodePath == selected?.nodePath)) return@any true
            val badge = marker.bounds ?: return@any false
            val row =
                screen.elements
                    .asSequence()
                    .filter { it.canTap }
                    .mapNotNull { it.bounds }
                    .filter { it.contains(badge) }
                    .minByOrNull { (it.right - it.left) * (it.bottom - it.top) } ?: badge
            selected?.bounds?.let { row.contains(it) } == true ||
                (point != null && point.first in row.left..row.right && point.second in row.top..row.bottom)
        }
    }

    private fun IntRect.contains(inner: IntRect): Boolean =
        inner.left >= left && inner.top >= top && inner.right <= right && inner.bottom <= bottom

    fun target(
        screen: Observation,
        action: Action,
    ): ScreenElement? {
        val id =
            when (action) {
                is Action.Tap -> action.target
                is Action.Type -> action.target
                is Action.Scroll -> action.target
                is Action.Swipe -> action.target
                is Action.LongPress -> action.target
                else -> null
            }
        if (id != null) return screen.elements.firstOrNull { it.id == id }
        val point =
            when (action) {
                is Action.TapAt -> action.x to action.y
                is Action.LongPressAt -> action.x to action.y
                else -> return null
            }
        return screen.elements
            .filter {
                val box = it.bounds ?: return@filter false
                point.first in box.left..box.right && point.second in box.top..box.bottom
            }.minByOrNull { element ->
                val box = checkNotNull(element.bounds)
                (box.right - box.left) * (box.bottom - box.top)
            }
    }

    private fun relatedTargets(
        screen: Observation,
        target: ScreenElement,
    ): List<ScreenElement> = if (target.nodePath == null) listOf(target) else screen.elements.filter { it.nodePath == target.nodePath }
}
