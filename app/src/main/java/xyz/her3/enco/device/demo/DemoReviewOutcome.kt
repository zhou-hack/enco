package xyz.her3.enco.device.demo

/** 一次示教录制的结局，决定回到 enco 后显示哪一种提示。 */
internal enum class DemoReviewOutcome {
    /** 录到了足够的步骤，进入确认页。 */
    REVIEW,

    /** 录到的步骤太少。 */
    TOO_FEW_STEPS,

    /** 要演示的应用没能打开或切到前台。 */
    APP_NOT_OPENED,
}
