package com.universalmedialibrary.services.collections

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.universalmedialibrary.data.MediaTypeCategory
import com.universalmedialibrary.data.local.entity.CollectionQuery
import com.universalmedialibrary.data.local.entity.CollectionQueryRule
import com.universalmedialibrary.data.local.entity.LogicalOperator
import com.universalmedialibrary.data.local.entity.QueryOperator
import com.universalmedialibrary.data.local.entity.SmartCollectionRule
import kotlinx.serialization.json.Json

/**
 * Builds parameterized SQLite queries for [SmartCollectionRule] using strict column whitelists
 * so untrusted or malformed rule definitions can never inject SQL.
 */
internal class SmartCollectionQueryBuilder(
    private val json: Json = Json { ignoreUnknownKeys = true }
) {

    fun build(rule: SmartCollectionRule, defaultMaxItems: Int = DEFAULT_MAX_ITEMS): SupportSQLiteQuery? {
        val parsedQuery = runCatching {
            json.decodeFromString<CollectionQuery>(rule.queryRules)
        }.getOrNull() ?: return null

        val args = mutableListOf<Any>()
        val whereParts = buildWhereParts(parsedQuery, rule.targetMediaTypes, args) ?: return null

        val sortExpr = SORT_COLUMN_WHITELIST[rule.sortBy.trim().lowercase()] ?: "mi.dateAdded"
        val sortDir = if (rule.sortDescending) "DESC" else "ASC"
        val limit = (rule.maxItems ?: defaultMaxItems).coerceAtLeast(1)
        args.add(limit)

        val sql = buildString {
            append(BASE_SELECT)
            append(" WHERE ")
            append(whereParts.joinToString(" AND "))
            append(" ORDER BY ")
            append(sortExpr)
            append(' ')
            append(sortDir)
            append(" LIMIT ?")
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    private fun buildWhereParts(
        parsedQuery: CollectionQuery,
        targetMediaTypesJson: String?,
        args: MutableList<Any>
    ): List<String>? {
        val ruleClauses = mutableListOf<String>()
        for (queryRule in parsedQuery.rules) {
            val clause = buildRuleClause(queryRule, args) ?: return null
            ruleClauses.add(clause)
        }

        val whereParts = mutableListOf<String>()
        if (ruleClauses.isNotEmpty()) {
            val joiner = when (parsedQuery.combineWith) {
                LogicalOperator.AND -> " AND "
                LogicalOperator.OR -> " OR "
            }
            whereParts.add("(${ruleClauses.joinToString(joiner)})")
        }

        buildMediaTypeClause(targetMediaTypesJson, args)?.let { whereParts.add(it) }
        return whereParts.takeIf { it.isNotEmpty() }
    }

    private fun buildMediaTypeClause(targetMediaTypesJson: String?, args: MutableList<Any>): String? {
        if (targetMediaTypesJson.isNullOrBlank()) return null
        val rawTypes = runCatching {
            json.decodeFromString<List<String>>(targetMediaTypesJson)
        }.getOrDefault(emptyList())
        val expanded = MediaTypeCategory.expandMediaTypes(rawTypes)
        if (expanded.isEmpty()) return null

        val placeholders = expanded.joinToString(", ") { "?" }
        args.addAll(expanded)
        return "mi.mediaType IN ($placeholders)"
    }

    private fun buildRuleClause(rule: CollectionQueryRule, args: MutableList<Any>): String? {
        val normalizedField = rule.field.trim().lowercase()
        return when (normalizedField) {
            "title" -> buildTitleClause(rule, args)
            "creator", "author" -> buildRelationClause(
                tableJoin = "item_person_role ipr INNER JOIN people p ON ipr.personId = p.personId",
                itemIdColumn = "ipr.itemId",
                valueColumn = "p.name",
                rule = rule,
                args = args
            )
            "genre" -> buildRelationClause(
                tableJoin = "item_genre ig INNER JOIN genre g ON ig.genreId = g.genreId",
                itemIdColumn = "ig.itemId",
                valueColumn = "g.name",
                rule = rule,
                args = args
            )
            "tag", "tags" -> buildRelationClause(
                tableJoin = "item_tags it INNER JOIN unified_tags ut ON it.tagId = ut.tagId",
                itemIdColumn = "it.itemId",
                valueColumn = "ut.name",
                rule = rule,
                args = args
            )
            else -> buildScalarFieldClause(normalizedField, rule, args)
        }
    }

    private fun buildTitleClause(rule: CollectionQueryRule, args: MutableList<Any>): String? {
        val titleExpr = "COALESCE(NULLIF(mc.title, ''), mi.fileName)"
        return when (rule.operator) {
            QueryOperator.EQUALS,
            QueryOperator.CONTAINS,
            QueryOperator.STARTS_WITH,
            QueryOperator.ENDS_WITH -> buildDualTitleCondition(rule, "OR", args)
            QueryOperator.NOT_EQUALS,
            QueryOperator.NOT_CONTAINS -> buildDualTitleCondition(rule, "AND", args)
            else -> buildTextCondition(titleExpr, rule, args)
        }
    }

    private fun buildDualTitleCondition(
        rule: CollectionQueryRule,
        combiner: String,
        args: MutableList<Any>
    ): String? {
        val titleArgs = mutableListOf<Any>()
        val fileArgs = mutableListOf<Any>()
        val mcClause = buildTextCondition("COALESCE(mc.title, '')", rule, titleArgs)
        val fileClause = buildTextCondition("mi.fileName", rule, fileArgs)
        return if (mcClause != null && fileClause != null) {
            args.addAll(titleArgs)
            args.addAll(fileArgs)
            "($mcClause $combiner $fileClause)"
        } else {
            null
        }
    }

    private fun buildRelationClause(
        tableJoin: String,
        itemIdColumn: String,
        valueColumn: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        val isNegated = rule.operator in NEGATED_OPERATORS
        val positiveOperator = when (rule.operator) {
            QueryOperator.NOT_EQUALS -> QueryOperator.EQUALS
            QueryOperator.NOT_CONTAINS -> QueryOperator.CONTAINS
            QueryOperator.NOT_IN -> QueryOperator.IN
            QueryOperator.IS_NULL -> QueryOperator.IS_NOT_NULL
            else -> rule.operator
        }
        val innerRule = rule.copy(operator = positiveOperator)
        val innerCondition = if (positiveOperator == QueryOperator.IS_NOT_NULL) {
            "$valueColumn IS NOT NULL"
        } else {
            buildTextCondition(valueColumn, innerRule, args) ?: return null
        }
        val prefix = if (isNegated) "NOT EXISTS" else "EXISTS"
        return "$prefix (SELECT 1 FROM $tableJoin WHERE $itemIdColumn = mi.itemId AND $innerCondition)"
    }

    private fun buildScalarFieldClause(
        normalizedField: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        val spec = SCALAR_FIELD_WHITELIST[normalizedField] ?: return null
        return when (spec.type) {
            FieldType.TEXT -> buildTextCondition(spec.sqlExpr, rule, args)
            FieldType.NUMERIC -> buildNumericCondition(spec.sqlExpr, rule, args)
            FieldType.BOOLEAN -> buildBooleanCondition(spec.sqlExpr, rule, args)
        }
    }

    private fun buildTextCondition(
        expr: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        return when (rule.operator) {
            QueryOperator.EQUALS -> {
                args.add(rule.value)
                "LOWER($expr) = LOWER(?)"
            }
            QueryOperator.NOT_EQUALS -> {
                args.add(rule.value)
                "LOWER($expr) != LOWER(?)"
            }
            QueryOperator.CONTAINS -> {
                args.add("%${rule.value}%")
                "LOWER($expr) LIKE LOWER(?)"
            }
            QueryOperator.NOT_CONTAINS -> {
                args.add("%${rule.value}%")
                "LOWER($expr) NOT LIKE LOWER(?)"
            }
            QueryOperator.STARTS_WITH -> {
                args.add("${rule.value}%")
                "LOWER($expr) LIKE LOWER(?)"
            }
            QueryOperator.ENDS_WITH -> {
                args.add("%${rule.value}")
                "LOWER($expr) LIKE LOWER(?)"
            }
            QueryOperator.IN, QueryOperator.NOT_IN -> buildTextInCondition(expr, rule, args)
            QueryOperator.IS_NULL -> "$expr IS NULL"
            QueryOperator.IS_NOT_NULL -> "$expr IS NOT NULL"
            else -> null
        }
    }

    private fun buildTextInCondition(
        expr: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        val values = rule.value.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (values.isEmpty()) return null
        val placeholders = values.joinToString(", ") { "?" }
        args.addAll(values)
        val keyword = if (rule.operator == QueryOperator.NOT_IN) "NOT IN" else "IN"
        return "LOWER($expr) $keyword ($placeholders)"
    }

    private fun buildNumericCondition(
        expr: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        return when (rule.operator) {
            QueryOperator.IS_NULL -> "$expr IS NULL"
            QueryOperator.IS_NOT_NULL -> "$expr IS NOT NULL"
            QueryOperator.BETWEEN -> buildNumericBetweenCondition(expr, rule, args)
            QueryOperator.IN, QueryOperator.NOT_IN -> buildNumericInCondition(expr, rule, args)
            else -> buildNumericComparisonCondition(expr, rule, args)
        }
    }

    private fun buildNumericBetweenCondition(
        expr: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        val first = parseNumeric(rule.value)
        val second = rule.value2?.let { parseNumeric(it) }
        return if (first != null && second != null) {
            args.add(first)
            args.add(second)
            "$expr BETWEEN ? AND ?"
        } else {
            null
        }
    }

    private fun buildNumericInCondition(
        expr: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        val values = rule.value.split(',').mapNotNull { parseNumeric(it.trim()) }
        return if (values.isNotEmpty()) {
            val placeholders = values.joinToString(", ") { "?" }
            args.addAll(values)
            val keyword = if (rule.operator == QueryOperator.NOT_IN) "NOT IN" else "IN"
            "$expr $keyword ($placeholders)"
        } else {
            null
        }
    }

    private fun buildNumericComparisonCondition(
        expr: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        val sqlOp = NUMERIC_OPERATOR_SQL[rule.operator]
        val numericValue = parseNumeric(rule.value)
        return if (sqlOp != null && numericValue != null) {
            args.add(numericValue)
            "$expr $sqlOp ?"
        } else {
            null
        }
    }

    private fun buildBooleanCondition(
        expr: String,
        rule: CollectionQueryRule,
        args: MutableList<Any>
    ): String? {
        val boolInt = when (rule.value.trim().lowercase()) {
            "true", "1", "yes" -> 1
            "false", "0", "no" -> 0
            else -> return null
        }
        return when (rule.operator) {
            QueryOperator.EQUALS -> {
                args.add(boolInt)
                "$expr = ?"
            }
            QueryOperator.NOT_EQUALS -> {
                args.add(boolInt)
                "$expr != ?"
            }
            else -> null
        }
    }

    private fun parseNumeric(raw: String): Number? {
        return raw.trim().toLongOrNull() ?: raw.trim().toDoubleOrNull()
    }

    private enum class FieldType {
        TEXT,
        NUMERIC,
        BOOLEAN
    }

    private data class FieldSpec(
        val sqlExpr: String,
        val type: FieldType
    )

    private companion object {
        const val DEFAULT_MAX_ITEMS = 100
        const val BASE_SELECT =
            "SELECT DISTINCT mi.itemId FROM media_items mi " +
                "LEFT JOIN metadata_common mc ON mi.itemId = mc.itemId " +
                "LEFT JOIN metadata_book mb ON mi.itemId = mb.itemId " +
                "LEFT JOIN reading_progress rp ON mi.itemId = rp.itemId"

        val NEGATED_OPERATORS = setOf(
            QueryOperator.NOT_EQUALS,
            QueryOperator.NOT_CONTAINS,
            QueryOperator.NOT_IN,
            QueryOperator.IS_NULL
        )

        val NUMERIC_OPERATOR_SQL = mapOf(
            QueryOperator.EQUALS to "=",
            QueryOperator.NOT_EQUALS to "!=",
            QueryOperator.GREATER_THAN to ">",
            QueryOperator.LESS_THAN to "<",
            QueryOperator.GREATER_OR_EQUAL to ">=",
            QueryOperator.LESS_OR_EQUAL to "<="
        )

        val SCALAR_FIELD_WHITELIST = mapOf(
            "filename" to FieldSpec("mi.fileName", FieldType.TEXT),
            "file_name" to FieldSpec("mi.fileName", FieldType.TEXT),
            "mediatype" to FieldSpec("mi.mediaType", FieldType.TEXT),
            "media_type" to FieldSpec("mi.mediaType", FieldType.TEXT),
            "series" to FieldSpec("mb.series", FieldType.TEXT),
            "publisher" to FieldSpec("mb.publisher", FieldType.TEXT),
            "language" to FieldSpec("mc.language", FieldType.TEXT),
            "year" to FieldSpec("mc.year", FieldType.NUMERIC),
            "rating" to FieldSpec("COALESCE(mc.userRating, mc.rating, mc.communityRating)", FieldType.NUMERIC),
            "dateadded" to FieldSpec("mi.dateAdded", FieldType.NUMERIC),
            "date_added" to FieldSpec("mi.dateAdded", FieldType.NUMERIC),
            "lastplayed" to FieldSpec("mi.lastPlayed", FieldType.NUMERIC),
            "last_played" to FieldSpec("mi.lastPlayed", FieldType.NUMERIC),
            "playcount" to FieldSpec("mi.playCount", FieldType.NUMERIC),
            "play_count" to FieldSpec("mi.playCount", FieldType.NUMERIC),
            "filesize" to FieldSpec("mi.fileSize", FieldType.NUMERIC),
            "file_size" to FieldSpec("mi.fileSize", FieldType.NUMERIC),
            "progress" to FieldSpec("rp.percentage", FieldType.NUMERIC),
            "isfavorite" to FieldSpec("mi.isFavorite", FieldType.BOOLEAN),
            "is_favorite" to FieldSpec("mi.isFavorite", FieldType.BOOLEAN)
        )

        val SORT_COLUMN_WHITELIST = mapOf(
            "dateadded" to "mi.dateAdded",
            "date_added" to "mi.dateAdded",
            "lastplayed" to "mi.lastPlayed",
            "last_played" to "mi.lastPlayed",
            "playcount" to "mi.playCount",
            "play_count" to "mi.playCount",
            "filename" to "mi.fileName",
            "file_name" to "mi.fileName",
            "title" to "COALESCE(NULLIF(mc.title, ''), mi.fileName)",
            "year" to "mc.year",
            "rating" to "COALESCE(mc.userRating, mc.rating, mc.communityRating)",
            "filesize" to "mi.fileSize",
            "file_size" to "mi.fileSize"
        )
    }
}
