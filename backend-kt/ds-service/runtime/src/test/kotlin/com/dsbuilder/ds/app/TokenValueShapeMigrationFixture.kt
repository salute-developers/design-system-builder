package com.dsbuilder.ds.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.sql.Connection
import java.util.UUID

/** История V25 с исходной, опубликованной и черновой границами без отключения предметных триггеров. */
internal class TokenValueShapeMigrationFixture(private val connection: Connection) {
    val owner: UUID = UUID.randomUUID()
    val base: UUID = UUID.randomUUID()
    val published: UUID = UUID.randomUUID()
    val draft: UUID = UUID.randomUUID()
    val tenant: UUID = UUID.randomUUID()
    val createdTenant: UUID = UUID.randomUUID()
    val changed: UUID
    val shapeOnly: UUID
    val deleted: UUID
    val created: UUID
    val initial: UUID

    init {
        execute("INSERT INTO design_systems(id,project_name,project_id) VALUES ('$owner','shapes','project')")
        boundary(base, "baseline", 0)
        execute(
            "INSERT INTO design_system_revisions(design_system_id,design_system_version_id," +
                "version_sequence_number,name) VALUES ('$owner','$base',0,'Shapes')",
        )
        tenant(tenant, base, 0)
        samples.forEach { value -> addValue(tenant, base, 0, value) }
        changed = addValue(tenant, base, 0, """{"fontSize":12,"lineHeight":16}""", "typography")
        shapeOnly = addValue(tenant, base, 0, "\"same\"")
        deleted = addValue(tenant, base, 0, "\"removed\"")
        boundary(published, "draft", 1)
        revision(changed, published, 1, """{"fontSize":14,"lineHeight":20}""")
        execute(
            "UPDATE design_system_versions SET status='published',version='1.0.0',published_at=now() " +
                "WHERE id='$published'",
        )
        boundary(draft, "draft", 2)
        revision(changed, draft, 2, """{"fontSize":16,"lineHeight":24}""")
        revision(shapeOnly, draft, 2, """["same"]""")
        revision(deleted, draft, 2, null, removed = true)
        tenant(createdTenant, draft, 2)
        initial = addValue(createdTenant, draft, 2, "\"120px\"")
        baseline(initial, "\"120px\"")
        created = addValue(createdTenant, draft, 2, """{"value":128}""")
        baseline(created, """{"value":120}""")
        samples.forEach { value -> baseline(addValue(createdTenant, draft, 2, value), value) }
        val palette = UUID.randomUUID()
        execute(
            "INSERT INTO palette(id,type,shade,saturation,value) VALUES ('$palette','general','fixture',1,'#123456')",
        )
        val reference = addValue(createdTenant, draft, 2, "[0.5]", "color", palette)
        baseline(reference, "[0.5]", palette)
    }

    fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    fun scalar(sql: String): String = connection.createStatement().use { statement ->
        statement.executeQuery(sql).use { rows ->
            check(rows.next())
            rows.getString(1)
        }
    }

    /** Полные физические строки; сравнение без `value` доказывает неизменность всех остальных полей. */
    fun rows(table: String, omitValue: Boolean = false): List<JsonElement> {
        val expression = if (omitValue) "to_jsonb(t)-'value'" else "to_jsonb(t)"
        return connection.createStatement().use { statement ->
            statement.executeQuery("SELECT $expression FROM $table t ORDER BY to_jsonb(t)::text").use { rows ->
                buildList { while (rows.next()) add(Json.parseToJsonElement(rows.getString(1))) }
            }
        }.sortedBy(JsonElement::toString)
    }

    private fun boundary(id: UUID, status: String, sequence: Int) = execute(
        "INSERT INTO design_system_versions(id,design_system_id,status,sequence_number,revision,published_at) " +
            "VALUES ('$id','$owner','$status',$sequence,0,NULL)",
    )

    private fun tenant(id: UUID, boundary: UUID, sequence: Int) {
        execute("INSERT INTO tenants(id,design_system_id) VALUES ('$id','$owner')")
        execute(
            "INSERT INTO tenant_revisions(tenant_id,design_system_id,design_system_version_id," +
                "version_sequence_number,name) VALUES ('$id','$owner','$boundary',$sequence,'theme-$id')",
        )
    }

    private fun addValue(
        tenant: UUID,
        boundary: UUID,
        sequence: Int,
        value: String?,
        type: String = "spacing",
        palette: UUID? = null,
    ): UUID {
        val token = UUID.randomUUID()
        val id = UUID.randomUUID()
        execute("INSERT INTO tokens(id,design_system_id) VALUES ('$token','$owner')")
        execute(
            "INSERT INTO token_revisions(token_id,design_system_id,design_system_version_id," +
                "version_sequence_number,name,type) " +
                "VALUES ('$token','$owner','$boundary',$sequence,'t-$token','$type')",
        )
        execute(
            "INSERT INTO token_values(id,design_system_id,token_id,tenant_id,platform,mode) " +
                "VALUES ('$id','$owner','$token','$tenant','web','light')",
        )
        revision(id, boundary, sequence, value, palette = palette)
        return id
    }

    private fun revision(
        id: UUID,
        boundary: UUID,
        sequence: Int,
        value: String?,
        removed: Boolean = false,
        palette: UUID? = null,
    ) {
        connection.prepareStatement(
            "INSERT INTO token_value_revisions(token_value_id,design_system_id,design_system_version_id," +
                "version_sequence_number,value,deleted,overridden,detached,palette_id) " +
                "VALUES (?,?,?, ?,?::jsonb,?,true,true,?)",
        ).use {
            it.setObject(1, id)
            it.setObject(2, owner)
            it.setObject(3, boundary)
            it.setInt(4, sequence)
            it.setString(5, value)
            it.setBoolean(6, removed)
            it.setObject(7, palette)
            it.executeUpdate()
        }
    }

    private fun baseline(id: UUID, value: String?, palette: UUID? = null) {
        connection.prepareStatement(
            "INSERT INTO token_value_creation_baselines(design_system_version_id,token_value_id," +
                "design_system_id,value,overridden,detached,palette_id) VALUES (?,?,?,?::jsonb,true,true,?)",
        ).use {
            it.setObject(1, draft)
            it.setObject(2, id)
            it.setObject(3, owner)
            it.setString(4, value)
            it.setObject(5, palette)
            it.executeUpdate()
        }
    }

    companion object {
        val samples = listOf(
            null, "null", "\"\"", "[]", "0.5", "true", "[0.5]", "\" \"", "\"#FFCF70FF\"", "\"120px\"",
            "\"{\\\"value\\\":120}\"", "{}", """{"value":120,"nested":{"unit":"dp"}}""",
            """["120px"]""", """[{"color":"#fff","blur":2},{"color":"#000","blur":4}]""",
            """["linear-gradient(#fff, #000)","#fff"]""",
        )
    }
}
