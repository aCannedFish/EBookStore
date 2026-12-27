"""运行期配置。

配置来源有两处，后者不覆盖前者：
1. 进程环境变量（命令行 export 的，优先级最高）；
2. 助手目录下的 ``.env`` 文件（复制 ``.env.example`` 改名即可，适合长期本地配置）。

所有配置都有默认值，不配置任何东西也能跑起来 —— 未设置 ``LLM_API_KEY`` 时
使用内置的离线替身模型。
"""

from __future__ import annotations

import os
import threading
from dataclasses import dataclass
from pathlib import Path

#: .env 的查找位置：先看包所在目录的上一级（ebook-agent/），再看当前工作目录。
#: 两个都读，所以无论从仓库根跑还是从助手目录跑，配置都生效。
AGENT_DOTENV_PATH = Path(__file__).resolve().parent.parent / ".env"
DOTENV_CANDIDATES = (
    AGENT_DOTENV_PATH,
    Path.cwd() / ".env",
)
_LLM_LOCK = threading.Lock()


def load_dotenv(paths: tuple[Path, ...] = DOTENV_CANDIDATES) -> None:
    """把 .env 里的键值对写进 os.environ。

    已经存在的环境变量不覆盖 —— 临时用 `LLM_MODEL=xxx ./run-local.sh` 覆盖文件里的配置，
    应该符合直觉。只做最简单的 KEY=VALUE 解析，不引入 python-dotenv 依赖。
    """
    for path in paths:
        if not path.is_file():
            continue
        for raw_line in path.read_text(encoding="utf-8").splitlines():
            line = raw_line.strip()
            if not line or line.startswith("#"):
                continue
            if line.startswith("export "):
                line = line[len("export "):].strip()
            key, separator, value = line.partition("=")
            if not separator:
                continue
            key = key.strip()
            value = value.strip().strip('"').strip("'")
            if key and key not in os.environ:
                os.environ[key] = value


load_dotenv()


def _env_float(name: str, default: float) -> float:
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    try:
        return float(raw)
    except ValueError:
        return default


def _env_int(name: str, default: int) -> int:
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    try:
        return int(raw)
    except ValueError:
        return default


DEFAULT_BASE_URL = "https://api.openai.com/v1"


def normalize_base_url(raw: str) -> str:
    """把 base_url 归一化成「服务根 + /v1」的形式。

    OpenAI 的 SDK 会在 base_url 后面自己拼 ``/chat/completions``，
    所以 base_url 填成完整的接口地址会变成 ``.../chat/completions/chat/completions``，
    服务端返回 404 NotFoundError —— 这个错误信息完全看不出是 URL 多写了一段。
    这里直接把多出来的后缀去掉，并且只去掉一次。
    """
    url = (raw or DEFAULT_BASE_URL).strip().rstrip("/")
    for suffix in ("/chat/completions", "/completions"):
        if url.endswith(suffix):
            return url[: -len(suffix)].rstrip("/")
    return url


@dataclass(frozen=True)
class LLMSettings:
    """OpenAI 兼容接口配置。

    base_url 指向即可切换供应商，例如：
      OpenAI          https://api.openai.com/v1
      DeepSeek        https://api.deepseek.com/v1
      通义千问兼容模式 https://dashscope.aliyuncs.com/compatible-mode/v1
    """

    base_url: str
    api_key: str
    model: str
    timeout_seconds: float
    temperature: float

    @classmethod
    def from_env(cls) -> "LLMSettings":
        return cls(
            base_url=normalize_base_url(os.environ.get("LLM_BASE_URL", "")),
            api_key=os.environ.get("LLM_API_KEY", ""),
            model=os.environ.get("LLM_MODEL", "gpt-4o-mini"),
            timeout_seconds=_env_float("LLM_TIMEOUT_SECONDS", 30.0),
            temperature=_env_float("LLM_TEMPERATURE", 0.2),
        )

    @property
    def configured(self) -> bool:
        return bool(self.api_key.strip())

    @property
    def endpoint(self) -> str:
        """真正被请求的地址。SDK 会在 base_url 后面拼 /chat/completions。"""
        return f"{self.base_url.rstrip('/')}/chat/completions"


@dataclass(frozen=True)
class ToolSettings:
    """工具层配置。"""

    #: 设置后 check_inventory 改从真实后端取库存；留空则使用内置模拟目录。
    bookstore_api_base: str
    #: 模拟外部比价接口的单次调用耗时（秒），用于演示超时与重试。
    competitor_latency_seconds: float
    #: 比价接口的超时阈值（秒）。超过该值即判定为上游超时。
    competitor_timeout_seconds: float
    #: 首次调用必定超时、重试才成功的一组 ISBN（模拟上游抖动）。
    transient_timeout_isbns: frozenset[str]
    #: 永久不可用的一组 ISBN（模拟上游整体故障，重试也没有意义）。
    permanently_down_isbns: frozenset[str]

    @classmethod
    def from_env(cls) -> "ToolSettings":
        return cls(
            bookstore_api_base=os.environ.get("BOOKSTORE_API_BASE", "http://127.0.0.1:8080").rstrip("/"),
            competitor_latency_seconds=_env_float("COMPETITOR_LATENCY_SECONDS", 0.4),
            competitor_timeout_seconds=_env_float("COMPETITOR_TIMEOUT_SECONDS", 1.0),
            # 量子物理：第一次比价超时，重试成功。
            transient_timeout_isbns=frozenset({"9787000000008"}),
            # Intorduction to Computing Systems：比价渠道整体不可用，重试无意义。
            permanently_down_isbns=frozenset({"9782000000003"}),
        )


@dataclass(frozen=True)
class AgentSettings:
    """Function Calling 循环配置。"""

    #: 单轮用户提问内允许的最大「模型 → 工具 → 模型」往返次数。
    max_tool_rounds: int
    #: 工具连续失败多少次后不再把错误丢回模型，直接给出兜底话术。
    max_consecutive_tool_errors: int

    @classmethod
    def from_env(cls) -> "AgentSettings":
        return cls(
            max_tool_rounds=_env_int("AGENT_MAX_TOOL_ROUNDS", 6),
            max_consecutive_tool_errors=_env_int("AGENT_MAX_TOOL_ERRORS", 3),
        )


LLM = LLMSettings.from_env()
TOOLS = ToolSettings.from_env()
AGENT = AgentSettings.from_env()


def mask_api_key(key: str) -> str:
    """脱敏显示 API Key，避免管理接口或页面明文回显完整密钥。"""
    clean = (key or "").strip()
    if not clean:
        return ""
    if len(clean) <= 8:
        return "****"
    return f"{clean[:4]}****{clean[-4:]}"


def get_llm_settings() -> LLMSettings:
    """读取当前生效的 LLM 配置（支持运行期热更新）。"""
    with _LLM_LOCK:
        return LLM


def _write_dotenv_updates(updates: dict[str, str], path: Path = AGENT_DOTENV_PATH) -> None:
    """就地更新 .env 中指定键值，保留原有注释和其他配置项。"""
    lines = path.read_text(encoding="utf-8").splitlines() if path.is_file() else []
    remaining = dict(updates)
    new_lines: list[str] = []
    for raw_line in lines:
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            new_lines.append(raw_line)
            continue
        body = stripped[len("export "):].strip() if stripped.startswith("export ") else stripped
        key, sep, _ = body.partition("=")
        key = key.strip()
        if sep and key in remaining:
            new_lines.append(f"{key}={remaining.pop(key)}")
        else:
            new_lines.append(raw_line)
    if remaining:
        if new_lines and new_lines[-1].strip() != "":
            new_lines.append("")
        for key, value in remaining.items():
            new_lines.append(f"{key}={value}")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(new_lines) + "\n", encoding="utf-8")


def update_llm_settings(
    *,
    base_url: str | None = None,
    model: str | None = None,
    api_key: str | None = None,
    clear_api_key: bool = False,
    timeout_seconds: float | None = None,
    temperature: float | None = None,
    persist: bool = True,
) -> LLMSettings:
    """校验并热更新运行期 LLM 配置，同时可选持久化到 ebook-agent/.env。"""
    global LLM
    with _LLM_LOCK:
        current = LLM
        next_base = normalize_base_url(base_url) if base_url is not None else current.base_url
        if not (next_base.startswith("http://") or next_base.startswith("https://")):
            raise ValueError("Base URL 必须以 http:// 或 https:// 开头")

        next_model = model.strip() if model is not None else current.model
        if not next_model:
            raise ValueError("模型名称不能为空")

        if clear_api_key:
            next_key = ""
        elif api_key is not None and api_key.strip() != "":
            next_key = api_key.strip()
        else:
            next_key = current.api_key

        next_timeout = current.timeout_seconds if timeout_seconds is None else float(timeout_seconds)
        if not (1.0 <= next_timeout <= 300.0):
            raise ValueError("超时时间需在 1～300 秒之间")

        next_temp = current.temperature if temperature is None else float(temperature)
        if not (0.0 <= next_temp <= 2.0):
            raise ValueError("采样温度需在 0.0～2.0 之间")

        updated = LLMSettings(
            base_url=next_base,
            api_key=next_key,
            model=next_model,
            timeout_seconds=next_timeout,
            temperature=next_temp,
        )
        updates = {
            "LLM_BASE_URL": next_base,
            "LLM_MODEL": next_model,
            "LLM_API_KEY": next_key,
            "LLM_TIMEOUT_SECONDS": str(next_timeout),
            "LLM_TEMPERATURE": str(next_temp),
        }
        os.environ.update(updates)
        if persist:
            _write_dotenv_updates(updates)
        LLM = updated
        return updated
