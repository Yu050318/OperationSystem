# 模拟磁盘文件系统

题目五的 Java/Spring Boot 模拟文件系统。使用 `data/disk` 保存 128 个 64 字节磁盘块；磁盘格式为原始 8192 字节镜像，FAT 位于块 0–1，根目录从块 2 开始。目录项每项 8 字节，每个目录块 8 项；目录满后用 FAT 链接续块。块 23 和 49 标记为坏块。

## 运行

需要 Java 21+ 和 Maven：

Windows 可双击 `start.bat` 启动开发版，或双击 `deploy.bat` 运行测试、打包并启动 jar。

```powershell
mvn spring-boot:run
```

启动后访问 `http://localhost:8080/` 打开文件系统界面。前端由 Spring Boot 静态资源提供，与 API 同源运行。

可用 `OS_DISK_PATH` 覆盖磁盘文件路径。测试命令：

```powershell
mvn test
```

## API

- `GET /api/fs/tree`：目录树
- `GET /api/fs/entries?path=/`：目录项
- `GET /api/fs/blocks`：磁盘块使用情况
- `POST /api/fs/operations`：执行文件系统操作

操作请求示例：

```json
{"operation":"mkdir","path":"/docs"}
```

可用操作：`mkdir`、`list`、`rmdir`、`create`、`open`、`read`、`write`、`close`、`delete`、`type`、`change`。`open` 的 `mode` 为 `read` 或 `write`；`read` 可带 `length`；`write` 使用 `content`；`change` 使用 `attribute`（0–7）。路径必须是绝对路径，文件名最多 3 个 ASCII 字符，扩展名最多 2 个 ASCII 字符。
