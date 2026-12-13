package io.github.xiaocan.tasks;

import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.Restore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.LocalDate;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class StartupBackupTest {
    @TempDir Path root;

    @Test void backupFollowsActualDatabaseAndNeverDestroysLastGoodCopy() throws Exception {
        JdbcDataSource data = new JdbcDataSource();
        data.setURL("jdbc:h2:file:" + root.resolve("isolated"));
        JdbcTemplate db = new JdbcTemplate(data);
        db.execute("create table before_upgrade (id integer)");
        db.update("insert into before_upgrade values (17)");
        DatabaseBackupTask job = new DatabaseBackupTask();
        ReflectionTestUtils.setField(job,"dataSource",data);
        Path archive=root.resolve("backups/xiaocan-"+LocalDate.now()+".zip");
        job.backup();
        assertTrue(Files.exists(archive));
        var first = Files.readAllBytes(archive);
        job.backup();
        assertArrayEquals(first,Files.readAllBytes(archive));
        Restore.execute(archive.toString(),root.resolve("restored").toString(),"isolated");
        JdbcDataSource restored = new JdbcDataSource();
        restored.setURL("jdbc:h2:file:" + root.resolve("restored/isolated")+";IFEXISTS=TRUE");
        assertEquals(17,new JdbcTemplate(restored).queryForObject("select id from before_upgrade",Integer.class));
    }
}
