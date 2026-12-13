package io.github.xiaocan.tasks;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;

import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * H2 数据库每日自动备份。
 * <p>
 * 库文件是 {@code ./data/xiaocan.mv.db}，此前没有任何备份：磁盘损坏/误删/升级失败
 * 都会直接丢掉全部用户、监控配置与推送历史。使用 H2 官方的 {@code BACKUP TO}
 * 在线备份语句（生成一致的 zip 快照，无需停服），保留最近 30 份。
 */
@Slf4j
@Component
public class DatabaseBackupTask {

    /** 保留的备份份数（30 份 ≈ 一个月，每天一份；zip 压缩后单份很小，磁盘无压力） */
    private static final int KEEP_BACKUPS = 30;

    @Resource
    private DataSource dataSource;
    private volatile Path database;
    private volatile Path directory;
    private volatile Long lastBackup;
    private volatile boolean failed;
    public record Status(Long bytes, Long lastBackupAt, boolean backupFailed, int copies) {}

    public Status status() {
        if (database == null || directory == null) return new Status(null,null,failed,0);
        try {
            return new Status(Files.size(database),lastBackup,failed,archives().size());
        } catch (Exception e) {
            return new Status(null,lastBackup,true,0);
        }
    }

    @Scheduled(cron = "0 30 3 * * ?")
    public void backup() {
        try {
            ensureBackup(false);
        } catch (Exception e) {
            failed = true;
            log.error("本地数据库备份失败，保留上次成功的备份",e);
        }
    }

    /** 写入临时文件并校验完整性后再发布。内存库、非 H2 数据源不写本机目录。 */
    public synchronized void ensureBackup(boolean beforeUpgrade) throws Exception {
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            if (!"H2".equals(conn.getMetaData().getDatabaseProductName())) return;
            try (var path = st.executeQuery("SELECT DATABASE_PATH()")) {
                if (!path.next() || path.getString(1) == null) return;
                database = Path.of(path.getString(1)+".mv.db").toAbsolutePath().normalize();
            }
            directory = database.getParent().resolve("backups");
            Files.createDirectories(directory);
            Path target = directory.resolve("xiaocan-" + LocalDate.now() + ".zip");
            if (!valid(target) || beforeUpgrade) {
                Path temporary = Files.createTempFile(directory,"writing-",".zip");
                try {
                    // H2 要求目标不存在。这个文件名由本进程独占。
                    Files.delete(temporary);
                    st.execute("BACKUP TO '" + temporary.toString().replace('\\','/').replace("'","''") + "'");
                    if (!valid(temporary)) throw new java.io.IOException("备份校验失败");
                    if (beforeUpgrade && valid(target)) {
                        target = directory.resolve("before-offer-refresh-" + LocalDate.now() + ".zip");
                    }
                    try {
                        Files.move(temporary,target,java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                        Files.move(temporary,target,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temporary);
                }
            }
            lastBackup = Files.getLastModifiedTime(target).toMillis();
            failed = false;
            var all = archives();
            for (int i=KEEP_BACKUPS;i<all.size();i++) Files.deleteIfExists(all.get(i));
        } catch (Exception e) {
            failed = true;
            throw e;
        }
    }

    private boolean valid(Path archive) {
        if (!Files.isRegularFile(archive)) return false;
        try (var input = new java.util.zip.ZipInputStream(Files.newInputStream(archive))) {
            for (var entry=input.getNextEntry(); entry != null; entry=input.getNextEntry()) {
                if (database.getFileName().toString().equals(entry.getName())) {
                    return input.transferTo(java.io.OutputStream.nullOutputStream()) > 0;
                }
            }
        } catch (java.io.IOException badArchive) {
            log.warn("未通过备份校验，重新生成当日备份");
        }
        return false;
    }

    private List<Path> archives() throws java.io.IOException {
        try (var paths = Files.list(directory)) {
            return paths.filter(p -> p.getFileName().toString().matches("xiaocan-\\d{4}-\\d{2}-\\d{2}\\.zip"))
                    .sorted(Comparator.reverseOrder()).toList();
        }
    }
}
