package dev.lmnaide.calendar.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CalendarDao {
    @Query("SELECT * FROM calendars ORDER BY id")
    fun observeAll(): Flow<List<CalendarEntity>>

    @Query("SELECT * FROM calendars ORDER BY id")
    suspend fun getAll(): List<CalendarEntity>

    @Query("SELECT * FROM calendars WHERE id = :id")
    suspend fun get(id: Long): CalendarEntity?

    @Query("SELECT COUNT(*) FROM calendars")
    suspend fun count(): Int

    @Insert
    suspend fun insert(calendar: CalendarEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(calendars: List<CalendarEntity>)

    @Query("DELETE FROM calendars")
    suspend fun deleteAll()

    @Update
    suspend fun update(calendar: CalendarEntity)

    @Delete
    suspend fun delete(calendar: CalendarEntity)
}

@Dao
interface TaskListDao {
    @Query("SELECT * FROM task_lists ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<TaskListEntity>>

    @Query("SELECT * FROM task_lists ORDER BY sortOrder ASC, id ASC")
    suspend fun getAll(): List<TaskListEntity>

    @Query("SELECT * FROM task_lists WHERE id = :id")
    suspend fun get(id: Long): TaskListEntity?

    @Insert
    suspend fun insert(list: TaskListEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(lists: List<TaskListEntity>)

    @Update
    suspend fun update(list: TaskListEntity)

    @Delete
    suspend fun delete(list: TaskListEntity)

    @Query("DELETE FROM task_lists")
    suspend fun deleteAll()
}

@Dao
interface EventDao {
    @Query("SELECT * FROM events")
    fun observeAll(): Flow<List<EventEntity>>

    @Query("SELECT * FROM events")
    suspend fun getAll(): List<EventEntity>

    @Query("SELECT * FROM events WHERE calendarId = :calendarId")
    suspend fun getByCalendar(calendarId: Long): List<EventEntity>

    @Query("SELECT * FROM events WHERE taskListId = :taskListId")
    suspend fun getByTaskList(taskListId: Long): List<EventEntity>

    @Query("UPDATE events SET taskListId = NULL WHERE taskListId = :taskListId")
    suspend fun clearTaskList(taskListId: Long)

    @Query("SELECT * FROM events WHERE id = :id")
    fun observe(id: Long): Flow<EventEntity?>

    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun get(id: Long): EventEntity?

    @Insert
    suspend fun insert(event: EventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(events: List<EventEntity>)

    @Query("DELETE FROM events")
    suspend fun deleteAll()

    @Update
    suspend fun update(event: EventEntity)

    @Delete
    suspend fun delete(event: EventEntity)
}
