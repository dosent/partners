export function PartnerPageHeading({ title, description, children, headingRef }) {
  return <header className="portal-page-heading">
    <div className="portal-page-heading-copy"><h1 ref={headingRef} tabIndex={headingRef ? -1 : undefined}>{title}</h1>{description&&<p>{description}</p>}</div>
    {children&&<div className="portal-page-actions">{children}</div>}
  </header>;
}
