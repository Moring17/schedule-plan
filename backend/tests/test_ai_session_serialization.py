"""在线聊天与心跳对同一会话的串行化测试。"""

import asyncio

from app.ai import chat, heartbeat


def test_chat_blocks_heartbeat_for_home_session(monkeypatch) -> None:
    async def scenario() -> None:
        chat_entered = asyncio.Event()
        release_chat = asyncio.Event()
        heartbeat_entered = asyncio.Event()

        async def fake_chat(*_args, **_kwargs):
            chat_entered.set()
            await release_chat.wait()
            yield {"kind": "done"}

        async def fake_heartbeat(*_args, **_kwargs):
            heartbeat_entered.set()
            return {"ok": True}

        monkeypatch.setattr(chat, "_run_chat_locked", fake_chat)
        monkeypatch.setattr(heartbeat, "_run_heartbeat_locked", fake_heartbeat)

        async def consume_chat() -> None:
            async for _event in chat.run_chat(None, "hello"):
                pass

        chat_task = asyncio.create_task(consume_chat())
        await chat_entered.wait()
        heartbeat_task = asyncio.create_task(
            heartbeat.run_heartbeat(None, force_window=True, force_idle=True)
        )
        await asyncio.sleep(0.05)

        assert not heartbeat_entered.is_set()
        release_chat.set()
        await chat_task
        assert (await heartbeat_task)["ok"] is True
        assert heartbeat_entered.is_set()

    asyncio.run(scenario())
