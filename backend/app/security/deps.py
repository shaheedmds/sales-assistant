from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.errors import Unauthorized
from app.models import User
from app.security.tokens import decode_access_token

_bearer = HTTPBearer(auto_error=False)


def current_user(request: Request, creds: HTTPAuthorizationCredentials | None = Depends(_bearer), db: Session = Depends(get_db)) -> User:
    if creds is None or creds.scheme.lower() != "bearer":
        raise Unauthorized("Missing bearer token")
    user_id = decode_access_token(creds.credentials)
    user = db.get(User, user_id)
    if user is None:
        raise Unauthorized("Account no longer exists")
    request.state.user_id = user.id
    return user
