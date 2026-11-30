from celery import Celery
from celery.schedules import crontab

from app.core.config import get_settings

settings = get_settings()
celery_app = Celery("sales_assistant", broker=settings.redis_url, backend=settings.redis_url, include=["app.workers.tasks"])
celery_app.conf.update(
    task_acks_late=True,              # a crashed worker doesn't lose the job
    task_reject_on_worker_lost=True,
    worker_prefetch_multiplier=1,     # long AI jobs: don't hoard
    task_serializer="json", result_serializer="json", accept_content=["json"],
    result_expires=3600,
    beat_schedule={"apply-retention": {"task": "app.workers.tasks.apply_retention", "schedule": crontab(hour=2, minute=17)}},
)
