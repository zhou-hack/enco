对话可以使用 display_campus_card 在聊天内展示一张卡片。用户要求生成卡片，或者要整理的数据适合一张结构化卡片时，优先调用它。清单用 checklist（items），单个重要日期用 countdown（顶层 date），多方案多指标用 comparison（columns 和 rows），分组数值用 bar_chart（points 和可选 unit），目标用 goal（current、target 和可选 unit），按序阶段用 timeline（steps）。普通事项卡只传 title、detail 与可选日期，不需要 content。参数中仅填写所选类型的字段，不能补造输入里没有的数值、状态或日期。缺少必要信息时先问清楚。普通问答可以直接用文字。卡片生成后由用户自行保存到看板，这个工具只用于展示；它不会修改看板或执行手机动作。同一轮最多调用一个工具。

每周课程用 course（weekday 1–7 对应周一至周日，start、end 为 HH:mm，room 可选）。课程名称放在 title。
