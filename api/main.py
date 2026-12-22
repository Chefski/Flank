import logging
import os
from contextlib import asynccontextmanager

import uvicorn
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from api.utils.rate_limiter import RateLimitMiddleware
from routers.v2_router import router as v2_router
from routers.v3_router import router as v3_router
from routers.vlr_router import router as vlr_router
from utils.cache_headers import CacheControlMiddleware
from utils.conditional import ConditionalGetMiddleware
from utils.constants import API_DESCRIPTION, API_PORT, API_TITLE, API_VERSION
from utils.http_client import close_http_client

logging.basicConfig(level=logging.INFO)
# httpx logs every request URL at INFO, and ours carry search terms and ids.
logging.getLogger("httpx").setLevel(logging.WARNING)
logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI):
    logger.info("Starting vlrggapi")
    yield
    logger.info("Shutting down — closing HTTP client")
    await close_http_client()


app = FastAPI(
    title=API_TITLE,
    description=API_DESCRIPTION,
    version=API_VERSION,
    docs_url="/",
    redoc_url=None,
    lifespan=lifespan,
)

# Starlette inserts each add_middleware() call at index 0 and builds the stack
# by wrapping in reverse, so the last one added is the outermost. Registration
# below is therefore innermost-first, giving (outermost -> innermost):
#   CORSMiddleware -> CacheControlMiddleware -> RateLimitMiddleware
#     -> ConditionalGetMiddleware
# CORS must stay outermost so even a 429 is readable by browsers instead of
# surfacing as an opaque network error. ConditionalGet sits inside the rate
# limiter on purpose: a 304 still consumes rate-limit budget and still carries
# the X-RateLimit-* headers. CacheControl wraps both so it sees their 429s and
# 304s and never gives either a shared-cache lifetime.
app.add_middleware(ConditionalGetMiddleware)
app.add_middleware(RateLimitMiddleware)
app.add_middleware(CacheControlMiddleware)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
    expose_headers=["Retry-After", "X-RateLimit-Limit", "X-RateLimit-Remaining", "X-Data-Stale"],
)

app.include_router(vlr_router)
app.include_router(v2_router)
app.include_router(v3_router)


@app.get("/version", tags=["Meta"])
def version():
    return {
        "version": API_VERSION,
        "default_api": "v3",
        "compatibility_api": "v2",
    }


if __name__ == "__main__":
    # Most PaaS hosts (Render, Railway, Heroku) inject the listen port at runtime;
    # fall back to the packaged default for local and Docker Compose use.
    port = int(os.environ.get("PORT", API_PORT))
    uvicorn.run("main:app", host="0.0.0.0", port=port)
