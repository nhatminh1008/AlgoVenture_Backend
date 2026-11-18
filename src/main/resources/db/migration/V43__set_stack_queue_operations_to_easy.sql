UPDATE algorithms
SET difficulty = 'Easy'
WHERE id IN ('stack-push', 'stack-pop', 'stack-peek', 'queue-enqueue', 'queue-dequeue', 'queue-peek')
  AND difficulty <> 'Easy';
