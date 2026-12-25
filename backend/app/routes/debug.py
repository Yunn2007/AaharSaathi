from fastapi import APIRouter, HTTPException

from app.db.client import check_db_connection

router = APIRouter(prefix="/api/v1/debug", tags=["debug"])


@router.get("/db-ping")
async def db_ping() -> dict[str, object]:
    """Verify live Supabase PostgreSQL connectivity and core schema tables."""
    try:
        table_counts = check_db_connection()
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=502,
            detail=f"Database check failed: {type(exc).__name__}: {exc}",
        ) from exc

    return {
        "status": "ok",
        "database": "supabase-postgres",
        "tables": table_counts,
    }
