package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.aop.CheckPermission
import com.now.nowbot.dao.GroupDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.isNotDefaultOrNull
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.qq.contact.Group
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.restrict.RestrictUtils.isGroupAdmin
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.throwable.botRuntimeException.PermissionException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.DataUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.FLAG_MODE
import com.now.nowbot.util.command.FLAG_QQ_GROUP
import com.now.nowbot.util.command.FLAG_QQ_ID
import com.now.nowbot.util.command.FLAG_RANGE
import org.springframework.stereotype.Service

@Service("SET_GROUP_MODE")
class SetGroupModeService (
    private val groupDao: GroupDao,
    private val imageService: ImageService,
): MessageService<SetGroupModeService.SetGroupParam>{

    data class SetGroupParam(val group: Long?, val mode: OsuMode)

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.SET_GROUP_MODE.matcher(messageText).find() || Instruction.VIEW_GROUP_MODE.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: DataValue<SetGroupParam>): Boolean {
        val m = Instruction.SET_GROUP_MODE.matcher(messageText)
        val m2 = Instruction.VIEW_GROUP_MODE.matcher(messageText)

        if (m.find()) {
            data.value = SetGroupParam(
                m.group(FLAG_QQ_ID)?.toLongOrNull() ?: m.group(FLAG_QQ_GROUP)?.toLongOrNull(),
                m.group(FLAG_MODE).toOsuMode())
        } else if (m2.find()) {
            data.value = SetGroupParam(0L - (m2.group(FLAG_RANGE)?.toLongOrNull() ?: 1L), OsuMode.DEFAULT)
        } else return false

        return true
    }

    private fun getGroupModeCharts(page: Int = 1): ByteArray {
        val entries = groupDao.allGroupMode.entries

        val supplier: (Map.Entry<Long, OsuMode>) -> List<String> = { entry ->
            listOf(entry.key.toString(), entry.value.fullName)
        }

        val str = DataUtil.getMarkDownChart(entries, page, supplier, """
                | 群聊 QQ | 默认游戏模式 |
                | :-- | :-: |
                """.trimIndent(), maxPerPage = 50)

        return imageService.getPanelA6(str, "group")
    }

    @Throws(Throwable::class)
    @CheckPermission(isSuperAdmin = true)
    override fun handleMessage(event: MessageEvent, param: SetGroupParam): ServiceCallStatistic? {
        val isSuperAdmin = event.isSuperAdmin()

        if (param.group != null && param.group < 0L && isSuperAdmin) {
            event.replyAsync(getGroupModeCharts(0 - param.group.toInt()))
            return ServiceCallStatistic.build(event, mode = param.mode)
        }

        val mode: OsuMode = param.mode

        val predeterminedMode = groupDao.getGroupMode(event)

        val isNotGroupAdmin = event.isGroupAdmin().not()

        val group = if (param.group != null) {
            if (isSuperAdmin || param.group == event.subject.contactID) {
                param.group
            } else {
                throw PermissionException.DeniedException.BelowSuperAdministrator()
            }
        } else if (event.subject is Group) {
            event.subject.contactID
        } else {
            // 必须群聊
            throw UnsupportedOperationException.NotGroup()
        }

        val text = if (predeterminedMode.isNotDefaultOrNull()) {
            if (isNotGroupAdmin) {
                if (mode.isNotDefault) {
                    // 无权限，想修改
                    "当前群聊绑定的游戏模式为：${predeterminedMode.fullName}。\n你没有修改群聊绑定游戏模式的权限。"
                } else {
                    // 无权限，不想修改
                    "当前群聊绑定的游戏模式为：${predeterminedMode.fullName}。"
                }
            } else {
                // 修改已有模式状态
                if (mode.isNotDefault) {
                    if (mode == predeterminedMode) {
                        // 与当前绑定一致，无需修改
                        "当前群聊绑定的游戏模式已经是：${predeterminedMode.fullName}，无需重复修改。"
                    } else {
                        groupDao.saveGroupMode(group, mode)
                        "已将群聊绑定的游戏模式 ${predeterminedMode.fullName} 修改为：${mode.fullName}。"
                    }
                } else {
                    groupDao.saveGroupMode(group, OsuMode.DEFAULT)
                    "已移除群聊绑定的游戏模式 ${predeterminedMode.fullName}。"
                }
            }
        } else {
            if (isNotGroupAdmin) {
                if (mode.isNotDefault) {
                    // 无权限，想修改
                    "当前群聊没有已绑定的游戏模式。\n你没有修改群聊绑定游戏模式的权限。"
                } else {
                    // 无权限，不想修改
                    "当前群聊没有已绑定的游戏模式。"
                }
            } else {
                // 赋予新模式状态
                if (mode.isNotDefault) {
                    groupDao.saveGroupMode(group, mode)
                    "已将群聊绑定的游戏模式修改为：${mode.fullName}。"
                } else {
                    "当前群聊没有已绑定的游戏模式。\n你可以输入 0(osu) / 1(taiko) / 2(catch) / 3(mania) 来修改群聊的绑定游戏模式。"
                }
            }
        }

        event.replyAsync(text)
        return ServiceCallStatistic.build(event, mode = param.mode)
    }
}
