package com.gapp.proxy.data.local.db

import androidx.room.TypeConverter
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.RuleMatchType
import com.gapp.proxy.core.model.RuleOutbound

class RoomTypeConverters {
    @TypeConverter
    fun protocolToString(value: Protocol): String = value.name

    @TypeConverter
    fun stringToProtocol(value: String): Protocol = Protocol.valueOf(value)

    @TypeConverter
    fun ruleMatchTypeToString(value: RuleMatchType): String = value.name

    @TypeConverter
    fun stringToRuleMatchType(value: String): RuleMatchType = RuleMatchType.valueOf(value)

    @TypeConverter
    fun ruleOutboundToString(value: RuleOutbound): String = value.name

    @TypeConverter
    fun stringToRuleOutbound(value: String): RuleOutbound = RuleOutbound.valueOf(value)
}
