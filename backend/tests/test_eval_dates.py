from evals.run_eval import eval_dates


def test_date_eval_set_stays_green():
    assert eval_dates() == 1.0
