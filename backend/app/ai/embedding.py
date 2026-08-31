"""本地 embedding：fastembed + BGE-small-zh，记忆语义检索与查重用。

隐私红线：模型跑在本机 CPU（ONNX），记忆内容不出外网（§14 决策）。
任何失败（包未装/模型下载失败/推理异常）都静默降级为 None，
调用方退回词面检索——绝不影响聊天与记忆主链路。
"""

import json
import logging
import math
import os

from app.config import get_settings

logger = logging.getLogger(__name__)

# hf-mirror 等镜像不支持 xet 协议（401），禁用后走传统 HTTP 下载
os.environ.setdefault("HF_HUB_DISABLE_XET", "1")

_model = None
_failed = False


def _get_model():
    global _model, _failed
    if _failed:
        return None
    if _model is None:
        try:
            from fastembed import TextEmbedding

            _model = TextEmbedding(model_name=get_settings().AI_EMBED_MODEL)
            logger.info("embedding 模型已加载：%s", get_settings().AI_EMBED_MODEL)
        except Exception as exc:  # noqa: BLE001 依赖缺失 / 模型下载失败都算降级
            _failed = True
            logger.warning("embedding 不可用，记忆检索退回词面模式：%s", exc)
            return None
    return _model


def available() -> bool:
    return _get_model() is not None


def embed_one(text: str) -> list[float] | None:
    """单条文本向量；不可用返回 None。"""
    vecs = embed_texts([text])
    return vecs[0] if vecs else None


def embed_texts(texts: list[str]) -> list[list[float]] | None:
    """批量向量；不可用返回 None。"""
    model = _get_model()
    if model is None:
        return None
    try:
        clean = [(t or "").strip()[:2000] for t in texts]
        return [v.tolist() for v in model.embed(clean, batch_size=32)]
    except Exception as exc:  # noqa: BLE001
        logger.warning("embedding 推理失败：%s", exc)
        return None


def cosine(a: list[float], b: list[float]) -> float:
    """余弦相似度（纯 python，千条级向量足够快）。"""
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(x * x for x in b))
    if na == 0 or nb == 0:
        return 0.0
    return dot / (na * nb)


def pack(vec: list[float]) -> str:
    return json.dumps([round(x, 6) for x in vec])


def unpack(raw: str | None) -> list[float] | None:
    if not raw:
        return None
    try:
        return json.loads(raw)
    except (ValueError, TypeError):
        return None
