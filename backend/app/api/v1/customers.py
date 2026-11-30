from fastapi import APIRouter, Depends, Query, Response
from sqlalchemy import or_, select
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.errors import AppError
from app.models import Customer, CustomerMemory, Interaction, User
from app.models.enums import CustomerStatus, MemoryValidity
from app.repositories.scoped import normalize_phone, owned_customer
from app.schemas.api import CustomerIn, CustomerOut, InteractionOut, MemoryOut, ResolveConflictIn
from app.security.deps import current_user
from app.services.deletion import delete_customer

router = APIRouter(prefix="/customers", tags=["customers"])


@router.get("", response_model=list[CustomerOut])
def list_customers(q: str = Query("", max_length=100), status: CustomerStatus | None = None, limit: int = Query(100, le=500), offset: int = 0,
                   user: User = Depends(current_user), db: Session = Depends(get_db)):
    stmt = select(Customer).where(Customer.user_id == user.id)
    if status:
        stmt = stmt.where(Customer.status == status)
    if q:
        like = f"%{q}%"
        digits = normalize_phone(q)
        conds = [Customer.name.ilike(like), Customer.company.ilike(like), Customer.location.ilike(like), Customer.address.ilike(like)]
        if digits:
            conds.append(Customer.phone_normalized.like(f"%{digits}%"))
        stmt = stmt.where(or_(*conds))
    return db.scalars(stmt.order_by(Customer.updated_at.desc()).limit(limit).offset(offset)).all()


@router.post("", response_model=CustomerOut)
def upsert_customer(body: CustomerIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """Idempotent: the device sends its own UUID, so retries and re-syncs update instead of duplicating."""
    data = body.model_dump(exclude={"id"})
    c = db.get(Customer, body.id) if body.id else None
    if c is not None and c.user_id != user.id:
        raise AppError("Invalid id", code="invalid_id", status_code=409)
    if c is None:
        c = Customer(id=body.id, user_id=user.id, **data) if body.id else Customer(user_id=user.id, **data)
        db.add(c)
    else:
        for k, v in data.items():
            setattr(c, k, v)
    c.phone_normalized = normalize_phone(body.phone_number)
    db.commit()
    return c


@router.get("/{customer_id}", response_model=CustomerOut)
def get_customer(customer_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    return owned_customer(db, user, customer_id)


@router.put("/{customer_id}", response_model=CustomerOut)
def update_customer(customer_id: str, body: CustomerIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    c = owned_customer(db, user, customer_id)
    for k, v in body.model_dump(exclude={"id"}).items():
        setattr(c, k, v)
    c.phone_normalized = normalize_phone(body.phone_number)
    db.commit()
    return c


@router.delete("/{customer_id}", status_code=204)
def remove_customer(customer_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    delete_customer(db, owned_customer(db, user, customer_id))
    return Response(status_code=204)


@router.get("/{customer_id}/timeline", response_model=list[InteractionOut])
def timeline(customer_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    owned_customer(db, user, customer_id)
    return db.scalars(select(Interaction).where(Interaction.customer_id == customer_id).order_by(Interaction.interaction_date.desc())).all()


@router.get("/{customer_id}/memory", response_model=list[MemoryOut])
def memory(customer_id: str, user: User = Depends(current_user), db: Session = Depends(get_db)):
    owned_customer(db, user, customer_id)
    return db.scalars(select(CustomerMemory).where(CustomerMemory.customer_id == customer_id).order_by(CustomerMemory.observed_at.desc())).all()


@router.post("/{customer_id}/memory/{memory_id}/resolve", response_model=list[MemoryOut])
def resolve_conflict(customer_id: str, memory_id: str, body: ResolveConflictIn, user: User = Depends(current_user), db: Session = Depends(get_db)):
    """The user decides which of two conflicting facts is right; nothing is deleted."""
    owned_customer(db, user, customer_id)
    m = db.get(CustomerMemory, memory_id)
    if m is None or m.customer_id != customer_id or m.validity_status != MemoryValidity.conflicting:
        raise AppError("That fact has no unresolved conflict", code="no_conflict", status_code=409)
    others = db.scalars(select(CustomerMemory).where(CustomerMemory.customer_id == customer_id, CustomerMemory.value_key == m.value_key,
                                                     CustomerMemory.id != m.id, CustomerMemory.validity_status == MemoryValidity.conflicting)).all()
    if body.keep == "this":
        m.validity_status = MemoryValidity.active
        for o in others:
            o.validity_status = MemoryValidity.superseded
    elif body.keep == "other":
        m.validity_status = MemoryValidity.superseded
        for o in others:
            o.validity_status = MemoryValidity.active
    else:
        for x in [m, *others]:
            x.validity_status = MemoryValidity.active
    db.commit()
    return [m, *others]
