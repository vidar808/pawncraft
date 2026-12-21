"""Keep an actual remote stack alive for Android instrumentation only."""
import argparse
import asyncio
import json
from pathlib import Path

from qa.remote.stack import Stack


async def run(output):
    s = Stack(output.parent / "tls")
    try:
        await s.start()
        # Plain TCP is tested only with a credential-free loopback server.
        # Keep the authenticated TLS and relay fixtures unchanged.
        anonymous = dict(s.config, auth_method="none", auth_token="", psk_key="")

        async def local_engine(reader, writer):
            await s.server.multiplex_handler(reader, writer, anonymous, s.server.NoopFirewall())

        config = s.android_config()
        config["tcpPort"] = await s.listen(local_engine)
        output.write_text(json.dumps(config))
        # Closing stdin is the parent's explicit shutdown signal.
        await asyncio.to_thread(input)
    except EOFError:
        pass
    finally:
        await s.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--ready", type=Path, required=True)
    args = parser.parse_args()
    asyncio.run(run(args.ready))
