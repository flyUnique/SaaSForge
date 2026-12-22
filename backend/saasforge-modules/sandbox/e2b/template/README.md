# E2B 受信执行模板

此模板为适配器的最小 Linux 依赖基线，不是已在真实 E2B 账号部署成功的凭证或证明。
E2B [官方模板文档](https://e2b.dev/docs/sdk-reference/python-sdk/v2.4.3/template)支持 Debian/Ubuntu Dockerfile 自定义模板；将构建后的模板 ID 配置到路由 `templateId`。

运行要求：

- 控制面 API key 引用的固定 purpose 为 `e2b-control`（所有生命周期与探测共用）；恢复 metadata 只包含可信实例/操作记录生成的非敏感明文系统标识与摘要编码，不使用独立密钥。Provider 凭据只按 `GLOBAL` / `APP` 绑定，不按 tenant 拆分；命令环境不接受 Secret 注入。
- `user` 账号固定 UID/GID `60000`，`/workspace` 归该账号；Core 工作区路径均相对此目录，`.` 表示工作区根。
- root 可运行 Python 3、`setpriv`、`prlimit`、libseccomp，并具备 `CAP_KILL` / `CAP_SETUID` / `CAP_SETGID` / `CAP_SETPCAP`；用户程序不获得这些能力。外层程序由 JAR 的 SHA-256 manifest 锁定，官方 envd Process API 显式 `root` 认证；用户环境只进入已降权且启用 `no_new_privs` 的最终程序。
- 内核必须提供 cgroup v2。只读继承 CPU quota 不高于请求上限时可直接使用，表示共享物理上界而非独占 CPU 预留。需要更细限制时，宿主必须向 root 委派启用了 CPU controller 的受信子树，并把绝对路径放入 root-owned、不可被组/其他用户修改的 `/etc/saasforge-e2b/cpu-cgroup-root`；文件和父目录不能是符号链接。不能由请求环境变量选择 cgroup。
- 镜像 Dockerfile 本身不能创建或承诺云宿主的 cgroup 委派。缺少可验证 quota/委派时执行显式拒绝 `SANDBOX_CPU_LIMIT_UNAVAILABLE`；不要把“模板创建成功”视为 CPU 策略已生效。
- 当前单进程输出总量有界（最多 64 MiB），wall-clock 最多 24 小时；超出受信 runner 支持范围的请求明确拒绝，不能静默忽略。逻辑沙箱生命周期仍独立于物理 E2B 会话的最长 24 小时，不增加逻辑 24 小时硬截止。

进程输出保存到 root-private、有总量限制的 spool，`PROCESS_ATTACH` 返回最多 64 KiB 的 stdout/stderr 字节及单调游标。PTY 也由受信 supervisor 管理；输入、resize、signal、kill 都保持当前逻辑进程与 root 保存的 PID/start-time 绑定，kill 不杀死 root supervisor。终态在 root 清理完成后可查询。envd 缓冲不作为持久输出事实源。

输入与 EOF 使用进程专有的 root-private Unix socket，双方校验内核 peer 身份；最终由该逻辑进程的 runner 写入自己持有的 stdin/PTY 描述符，不按可复用的原生 PID 投递。原生 stdin 只承载 bootstrap 首条配置，后续字节不转发给用户命令。每个输入操作支持最多 1 MiB，使用调用方操作截止时间；持久化 intent/receipt 使同一 operation 重试不会重复输入，部分写入或回执不明保持 Unknown。回执按逻辑进程生命周期保留，不设输入次数硬上限、不通过删除回执允许重放。等待退出读取 root-owned 终态记录，不依赖已退出进程仍保留在 envd Connect 缓冲中。

文件读写使用普通 `user` 身份的固定 Python `-I` helper，通过官方 Process API 的 stdin JSON 传输最多 1 MiB 的块，支持任意 offset、重复块和最终全文件 digest。不会部署 HTTP sidecar，也不会每块重新下载/上传整文件。

`mkdir.createParents`、`remove.recursive`、`move.replaceExisting` 由同一个普通用户 helper 精确执行。非递归删除非空目录会拒绝；非覆盖移动使用 Linux `renameat2(RENAME_NOREPLACE)` 原子拒绝已存在目标（包括悬空符号链接），内核不支持时返回 `ATOMIC_MOVE_UNAVAILABLE`，不会用有竞态的“先检查后覆盖”。跨文件系统移动返回 `CROSS_DEVICE_MOVE_UNSUPPORTED`，非空目录不能被隐式递归替换；不回退为可能丢失数据的 copy/delete。创建多级目录或递归删除中途失败时保留“不确定已生效”语义，禁止自动重放。

云验收仍需账号凭据、此模板实际构建 ID、官方 root/user envd 认证、private traffic token、以及上述内核/CPU 条件；本地协议 fixture 与隔离 Docker 测试不能替代真实云 gate。
